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
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.chart.SavedBarSelection
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.insights.ChangeLabel
import com.wineff.akonmoney.ui.feature.insights.ChartBar
import com.wineff.akonmoney.ui.feature.insights.InsightsConstants
import com.wineff.akonmoney.ui.feature.insights.changeOf
import com.wineff.akonmoney.ui.feature.insights.mergeDrills
import com.wineff.akonmoney.ui.feature.insights.money
import com.wineff.akonmoney.ui.feature.insights.monthOrNull
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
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
data class DrillRow(val id: Long, val note: String, val tags: List<Tag>, val time: LocalTime?, val amount: String)

@Immutable
data class DrillDay(val date: LocalDate, val total: String, val rows: List<DrillRow>)

@Immutable
data class DrillState(
    val load: LoadState = LoadState.Loading,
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
    val monthSelection: BarSelection = BarSelection(),
    val selectedMonths: List<YearMonth> = emptyList(),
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
    private val loadRetry = LoadRetry()
    private val selectedTag = savedState.getStateFlow<Long?>(InsightsConstants.TAG_STATE_KEY, null)
    private val monthSelection =
        savedState
            .getStateFlow<SavedBarSelection?>(InsightsConstants.DRILL_MONTH_STATE_KEY, null)
            .map(BarSelection::restore)
    private val base = reports.drillDown(filterOf(drill), drill.from, drill.to, today)
    private val detail =
        combine(base, monthSelection, ::Pair).flatMapLatest { (base, chosen) ->
            val months = chosen.effective(base.months.map { it.month.toString() }).orEmpty().mapNotNull(::monthOrNull)
            if (months.isEmpty()) {
                flowOf(null)
            } else {
                combine(
                    months.map { month ->
                        reports.drillDown(filterFor(drill, month), month.atDay(1), month.atEndOfMonth(), today)
                    },
                ) { parts -> Detail(chosen, months, parts.singleOrNull() ?: mergeDrills(parts.toList(), base)) }
            }
        }

    private val money =
        currency.mainCurrency().flatMapLatest { main -> reports.spendingTiers(main.exponent).map { main to it } }

    val state: StateFlow<DrillState> =
        combine(base, detail, tags.tags(), money, combine(selectedTag, monthSelection, ::Pair)) {
                base,
                detail,
                allTags,
                (main, tiers),
                (tag, chosen),
            ->
            drillState(base, detail, allTags, main, tiers, tag, today).copy(monthSelection = chosen)
        }.recoverLoad(loadRetry) { DrillState(load = LoadState.Error, drill = drill, today = today) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS),
                DrillState(drill = drill, today = today),
            )

    fun retry() = loadRetry.retry()

    fun selectTag(id: Long?) {
        savedState[InsightsConstants.TAG_STATE_KEY] = id?.takeIf { it != selectedTag.value }
    }

    fun selectMonths(selection: BarSelection) {
        savedState[InsightsConstants.DRILL_MONTH_STATE_KEY] = selection.takeUnless { it.isEmpty }?.save()
    }

    private data class Detail(val selection: BarSelection, val months: List<YearMonth>, val result: DrillDown)

    private fun drillState(
        base: DrillDown,
        detail: Detail?,
        allTags: List<Tag>,
        main: Currency,
        tiers: List<SpendingTier>,
        selected: Long?,
        today: LocalDate,
    ): DrillState {
        val format = main.format()
        val result = detail?.result ?: base
        val months = detail?.months.orEmpty()
        val month = months.singleOrNull()
        val shown = result.expenses.filter { expense -> selected == null || expense.tags.any { it.id == selected } }
        return DrillState(
            load = LoadState.Content,
            drill = drill,
            today = today,
            from = result.from,
            to = result.to,
            total = money(result.totalMinor, format),
            change = changeOf(result.baselineMinor, result.changePct),
            share = result.sharePct.roundToInt(),
            count = result.count,
            average = money(result.avgPerTxMinor, format),
            months =
            base.months.map { value ->
                ChartBar(
                    key = value.month.toString(),
                    value = value.totalMinor.toDouble(),
                    highlighted = value.month == YearMonth.from(base.to),
                    amount = money(value.totalMinor, format),
                )
            },
            tags = result.tags.map { DrillTagChip(it.id, it.name, it.color, money(it.totalMinor, format)) },
            selectedTag = selected,
            days =
            shown.groupBy { it.spentOn }.map { (date, rows) ->
                DrillDay(
                    date = date,
                    total = formatMoney(rows.sumOf { it.mainAmountMinor }, format, FractionMode.Auto),
                    rows = rows.map { it.toRow(main) },
                )
            },
            history =
            historySeed(
                month?.let { drillFor(drill, it) }
                    ?: detail?.let { drill.copy(from = result.from, to = result.to) }
                    ?: drill,
                result,
                allTags,
                tiers,
            ),
            selectedMonths = months,
        )
    }

    private fun Expense.toRow(main: Currency): DrillRow = DrillRow(
        id = id,
        note = notes,
        tags = tags,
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

internal fun historySeed(
    drill: InsightDrill,
    result: DrillDown,
    tags: List<Tag>,
    tiers: List<SpendingTier>,
): HistorySeed? {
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

        InsightDrillKind.Tier -> tierSeed(drill.key, tiers)?.let { (min, max) ->
            window.copy(minAmountMinor = min, maxAmountMinor = max)
        }
    }
}

internal fun tierSeed(label: String, tiers: List<SpendingTier>): Pair<Long?, Long?>? =
    tiers.firstOrNull { it.label == label }?.let { it.minMinor to it.maxMinor }
