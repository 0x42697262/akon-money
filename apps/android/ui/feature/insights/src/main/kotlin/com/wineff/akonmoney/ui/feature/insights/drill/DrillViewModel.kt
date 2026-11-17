package com.wineff.akonmoney.ui.feature.insights.drill

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.feature.insights.ChangeLabel
import com.wineff.akonmoney.ui.feature.insights.ChartBar
import com.wineff.akonmoney.ui.feature.insights.InsightsConstants
import com.wineff.akonmoney.ui.feature.insights.changeOf
import com.wineff.akonmoney.ui.feature.insights.money
import com.wineff.akonmoney.ui.feature.insights.monthOrNull
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt

@Immutable
data class DrillTagChip(val id: Long, val name: String, val color: String, val total: String)

@Immutable
data class DrillRow(
    val id: Long,
    val note: String,
    val tagNames: List<String>,
    val firstTag: Tag?,
    val time: LocalTime?,
    val amount: String,
)

@Immutable
data class DrillDay(val date: LocalDate, val total: String, val rows: List<DrillRow>)

@Immutable
data class DrillState(
    val loading: Boolean = true,
    val drill: InsightDrill,
    val today: LocalDate,
    val from: LocalDate = drill.from,
    val to: LocalDate = drill.to,
    val total: String = "",
    val change: ChangeLabel = ChangeLabel.None,
    val share: Int = 0,
    val count: Long = 0,
    val average: String = "",
    val months: List<ChartBar> = emptyList(),
    val tags: List<DrillTagChip> = emptyList(),
    val selectedTag: Long? = null,
    val days: List<DrillDay> = emptyList(),
    val history: HistorySeed? = null,
    val selectedMonth: YearMonth? = null,
)

class DrillViewModel(
    private val savedState: SavedStateHandle,
    private val drill: InsightDrill,
    reports: ReportRepository,
    tags: TagRepository,
    currency: CurrencyRepository,
    private val zone: ZoneId,
    today: LocalDate,
) : ViewModel() {
    private val selectedTag = savedState.getStateFlow<Long?>(InsightsConstants.TAG_STATE_KEY, null)
    private val selectedMonth =
        savedState.getStateFlow<String?>(InsightsConstants.DRILL_MONTH_STATE_KEY, null).map { it?.let(::monthOrNull) }
    private val base = reports.drillDown(filterOf(drill), drill.from, drill.to, today)
    private val detail =
        selectedMonth.flatMapLatest { month ->
            if (month == null) {
                flowOf(null)
            } else {
                reports.drillDown(filterFor(drill, month), month.atDay(1), month.atEndOfMonth(), today).map {
                    month to it
                }
            }
        }

    val state: StateFlow<DrillState> =
        combine(base, detail, tags.tags(), currency.mainCurrency(), selectedTag) { base, detail, allTags, main, tag ->
            drillState(base, detail, allTags, main, tag, today)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS),
            DrillState(drill = drill, today = today),
        )

    fun selectTag(id: Long?) {
        savedState[InsightsConstants.TAG_STATE_KEY] = id?.takeIf { it != selectedTag.value }
    }

    fun selectMonth(key: String?) {
        savedState[InsightsConstants.DRILL_MONTH_STATE_KEY] = key?.takeIf { monthOrNull(it) != null }
    }

    private fun drillState(
        base: DrillDown,
        detail: Pair<YearMonth, DrillDown>?,
        allTags: List<Tag>,
        main: Currency,
        selected: Long?,
        today: LocalDate,
    ): DrillState {
        val format = main.format()
        val result = detail?.second ?: base
        val month = detail?.first
        val shown = result.expenses.filter { expense -> selected == null || expense.tags.any { it.id == selected } }
        return DrillState(
            loading = false,
            drill = drill,
            today = today,
            from = result.from,
            to = result.to,
            total = money(result.total, format),
            change = changeOf(result.baseline, result.changePct),
            share = result.sharePct.roundToInt(),
            count = result.count,
            average = money(result.avgPerTx, format),
            months =
            base.months.map { value ->
                ChartBar(
                    key = value.month.toString(),
                    value = value.total,
                    highlighted = value.month == YearMonth.from(base.to),
                    amount = money(value.total, format),
                )
            },
            tags = result.tags.map { DrillTagChip(it.id, it.name, it.color, money(it.total, format)) },
            selectedTag = selected,
            days =
            shown.groupBy { it.spentOn }.map { (date, rows) ->
                DrillDay(
                    date = date,
                    total = formatMoney(rows.sumOf { it.mainAmountMinor }, format, FractionMode.Auto),
                    rows = rows.map { it.toRow(main) },
                )
            },
            history = historySeed(month?.let { drillFor(drill, it) } ?: drill, result, allTags, main),
            selectedMonth = month,
        )
    }

    private fun Expense.toRow(main: Currency): DrillRow = DrillRow(
        id = id,
        note = notes,
        tagNames = tags.map { it.name },
        firstTag = tags.firstOrNull(),
        time = timeOf(spentAt),
        amount = formatMoney(mainAmountMinor, main.format(), FractionMode.Auto),
    )

    private fun timeOf(spentAt: String): LocalTime? = try {
        OffsetDateTime.parse(spentAt).atZoneSameInstant(zone).toLocalTime()
    } catch (_: DateTimeParseException) {
        null
    }
}

internal fun filterOf(drill: InsightDrill): DrillFilter = when (drill.kind) {
    InsightDrillKind.Category -> DrillFilter.Group(GroupBy.Category, drill.key)
    InsightDrillKind.Tag -> DrillFilter.Group(GroupBy.Tag, drill.key)
    InsightDrillKind.Weekday -> DrillFilter.Weekday(DayOfWeek.of(drill.key.toInt()))
    InsightDrillKind.Month -> DrillFilter.Month(YearMonth.parse(drill.key))
    InsightDrillKind.Tier -> DrillFilter.Tier(drill.key)
}

internal fun drillFor(drill: InsightDrill, month: YearMonth): InsightDrill = when (drill.kind) {
    InsightDrillKind.Month -> InsightDrill(
        InsightDrillKind.Month,
        month.toString(),
        month.atDay(1),
        month.atEndOfMonth(),
    )

    else -> drill.copy(from = month.atDay(1), to = month.atEndOfMonth())
}

internal fun filterFor(drill: InsightDrill, month: YearMonth): DrillFilter = filterOf(drillFor(drill, month))

internal fun historySeed(drill: InsightDrill, result: DrillDown, tags: List<Tag>, main: Currency): HistorySeed? {
    val window = HistorySeed(from = result.from, to = result.to)
    return when (drill.kind) {
        InsightDrillKind.Category ->
            tags.filter { it.category == drill.key }.map { it.id }.takeIf { it.isNotEmpty() }
                ?.let { window.copy(tagIds = it) }

        InsightDrillKind.Tag ->
            tags.filter { it.name == drill.key }.map { it.id }.takeIf { it.isNotEmpty() }
                ?.let { window.copy(tagIds = it) }

        InsightDrillKind.Weekday -> window.copy(weekdays = listOf(drill.key.toInt()))

        InsightDrillKind.Month -> window

        InsightDrillKind.Tier -> tierSeed(drill.key, main.exponent)?.let { (min, max) ->
            window.copy(minAmountMinor = min, maxAmountMinor = max)
        }
    }
}

internal fun tierSeed(label: String, exponent: Int): Pair<Long?, Long?>? {
    val index = InsightsConstants.TIER_MAXIMA.indexOfFirst { it.first == label }
    if (index < 0) return null
    val toMinor = { major: Long -> BigDecimal.valueOf(major).movePointRight(exponent).toLong() }
    val min = InsightsConstants.TIER_MAXIMA.getOrNull(index - 1)?.second?.let { toMinor(it) + 1 }
    val max = InsightsConstants.TIER_MAXIMA[index].second?.let(toMinor)
    return min to max
}
