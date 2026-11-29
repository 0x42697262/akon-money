package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.chart.SavedBarSelection
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.compare.compareSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.inflationSummary
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.projection.projectionSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.unusualSummary
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class ReportSources(
    val income: IncomeRepository,
    val projection: ProjectionRepository,
    val compare: CompareRepository,
    val tags: TagRepository,
    val unusual: UnusualRepository,
)

private val WEEKDAY_KEYS = (DayOfWeek.MONDAY.value..DayOfWeek.SUNDAY.value).map { it.toString() }

class InsightsViewModel(
    private val savedState: SavedStateHandle,
    private val reports: ReportRepository,
    private val preferences: PreferencesRepository,
    sources: ReportSources,
    currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val tab = savedState.getStateFlow(InsightsConstants.TAB_STATE_KEY, InsightsTab.Overview)
    private val dialog = MutableStateFlow<InsightsDialog?>(null)
    private val prefs = preferences.preferences()
    private val period = prefs.map { it.insightsPeriod }.distinctUntilChanged()
    private val groupBy = prefs.map { it.insightsGroupBy }.distinctUntilChanged()
    private val monthlyRange = prefs.map { it.insightsMonthlyRange }.distinctUntilChanged()
    private val yearRange =
        DateRange(YearMonth.from(today).minusMonths(InsightsConstants.MONTHS_SHOWN - 1).atDay(1), today)
    private val year = reports.analyzeSpending(yearRange)

    private val firstSpentOn = reports.firstSpentOn().distinctUntilChanged()
    private val twelveMonthKeys =
        (InsightsConstants.MONTHS_SHOWN - 1 downTo 0).map { YearMonth.from(today).minusMonths(it).toString() }
    private val monthSelection =
        savedState.getStateFlow<SavedBarSelection?>(InsightsConstants.MONTH_STATE_KEY, null).map(BarSelection::restore)
    private val selectedMonths =
        monthSelection.map { chosen ->
            val keys = (twelveMonthKeys + chosen.included).distinct().sorted()
            chosen.effective(keys).orEmpty().mapNotNull(::monthOrNull)
        }
    private val weekdaySelection =
        savedState.getStateFlow<SavedBarSelection?>(
            InsightsConstants.WEEKDAY_STATE_KEY,
            null,
        ).map(BarSelection::restore)
    private val selectedWeekdays =
        weekdaySelection.map { chosen -> chosen.effective(WEEKDAY_KEYS).orEmpty().map { DayOfWeek.of(it.toInt()) } }
    private val selectedDay =
        savedState.getStateFlow<String?>(InsightsConstants.DAY_STATE_KEY, null).map { it?.let(::dateOrNull) }

    private val data =
        combine(period, groupBy, monthlyRange, firstSpentOn, selectedMonths, ::Inputs).flatMapLatest { inputs ->
            val periodRange = inputs.period.resolve(today, inputs.firstSpentOn)
            val months = inputs.selectedMonths
            val ranges =
                monthRuns(months).map { run -> DateRange(run.first().atDay(1), run.last().atEndOfMonth()) }
                    .ifEmpty { listOf(periodRange) }
            val from = checkNotNull(ranges.first().from)
            val to = checkNotNull(ranges.last().to)
            val periodReport = if (months.isEmpty()) flowOf(null) else reports.analyzeSpending(periodRange)
            combine(
                mergedOverview(ranges, inputs.groupBy),
                mergedReport(ranges),
                periodReport,
                year,
                currency.mainCurrency(),
            ) { overview, report, periodReport, year, main ->
                val window = Window(from, to)
                val format = main.format()
                window to InsightsState(
                    loading = false,
                    range = inputs.period.range,
                    from = from,
                    to = minOf(to, today).coerceAtLeast(from),
                    groupBy = inputs.groupBy,
                    empty = year.monthly.isEmpty() && overview.count == 0L && months.isEmpty(),
                    overview = overviewUi(overview, report, year, inputs.groupBy, window, today, format),
                    categories = groupRows(report, inputs.groupBy, window, format),
                    trends =
                    trendsUi(report, year, inputs.monthlyRange, window, today, format, periodReport ?: report),
                    days = daysUi(report, window, format),
                    selectedMonths = months,
                )
            }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS), replay = 1)

    private val weekdayLists =
        combine(data, selectedWeekdays, currency.mainCurrency(), ::Triple).flatMapLatest { (loaded, weekdays, main) ->
            val window = loaded.first
            if (weekdays.isEmpty()) {
                flowOf(null)
            } else {
                combine(
                    weekdays.map { day -> reports.drillDown(DrillFilter.Weekday(day), window.from, window.to, today) },
                ) { drills -> weekdayLists(drills.flatMap { it.expenses }, main.format()) }
            }
        }
    private val selections = combine(monthSelection, weekdaySelection, selectedWeekdays, ::Triple)
    private val inflation =
        combine(sources.income.lifestyleInflation(today), currency.mainCurrency()) { result, main ->
            inflationSummary(result, main.format())
        }
    private val projectionEntry =
        combine(sources.projection.projection(), currency.mainCurrency()) { data, main ->
            projectionSummary(data, main.format())
        }
    private val compareEntry = combine(sources.compare.selection(), sources.tags.tags(), ::compareSummary)
    private val unusualEntry = sources.unusual.report(DateRange()).map { unusualSummary(it, today) }
    private val reportEntries = combine(inflation, projectionEntry, compareEntry, unusualEntry, ::ReportEntries)

    val state: StateFlow<InsightsState> =
        combine(data, weekdayLists, selections, selectedDay, combine(tab, dialog, reportEntries, ::Triple)) {
                (_, data),
                lists,
                (months, weekdays, chosenDays),
                day,
                (tab, dialog, entries),
            ->
            data.copy(
                tab = tab,
                dialog = dialog,
                inflation = entries.inflation,
                projection = entries.projection,
                compare = entries.compare,
                unusual = entries.unusual,
                monthSelection = months,
                weekdaySelection = weekdays,
                selectedWeekdays = chosenDays,
                selectedDay = day,
                days =
                data.days?.let { days ->
                    lists?.let { (topDays, topTransactions) ->
                        days.copy(topDays = topDays, topTransactions = topTransactions)
                    } ?: days
                },
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS),
            InsightsState(),
        )

    fun selectMonths(selection: BarSelection) {
        savedState[InsightsConstants.MONTH_STATE_KEY] = selection.takeUnless { it.isEmpty }?.save()
        savedState[InsightsConstants.DAY_STATE_KEY] = null
    }

    fun selectWeekdays(selection: BarSelection) {
        savedState[InsightsConstants.WEEKDAY_STATE_KEY] = selection.takeUnless { it.isEmpty }?.save()
    }

    private fun mergedOverview(ranges: List<DateRange>, groupBy: GroupBy): Flow<Overview> = combine(
        ranges.map { reports.overview(checkNotNull(it.from), checkNotNull(it.to), today, groupBy) },
    ) { parts -> parts.singleOrNull() ?: mergeOverviews(parts.toList()) }

    private fun mergedReport(ranges: List<DateRange>): Flow<AnalyticsReport> =
        combine(ranges.map { reports.analyzeSpending(it) }) { parts ->
            parts.singleOrNull() ?: mergeReports(parts.toList())
        }

    fun selectDay(date: LocalDate?) {
        savedState[InsightsConstants.DAY_STATE_KEY] = date?.toString()
    }

    private fun clearSelections() {
        savedState[InsightsConstants.MONTH_STATE_KEY] = null
        savedState[InsightsConstants.WEEKDAY_STATE_KEY] = null
        savedState[InsightsConstants.DAY_STATE_KEY] = null
    }

    fun selectTab(next: InsightsTab) {
        savedState[InsightsConstants.TAB_STATE_KEY] = next
    }

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            dialog.value = InsightsDialog.CustomRange
            return
        }
        clearSelections()
        viewModelScope.launch { preferences.setInsightsPeriod(InsightsPeriod(range)) }
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        dialog.value = null
        clearSelections()
        viewModelScope.launch {
            preferences.setInsightsPeriod(InsightsPeriod(InsightsRange.Custom, minOf(from, to), maxOf(from, to)))
        }
    }

    fun setGroupBy(next: GroupBy) {
        viewModelScope.launch {
            if (prefs.first().insightsGroupBy != next) preferences.setInsightsGroupBy(next)
        }
    }

    fun openCustomRange() {
        dialog.value = InsightsDialog.CustomRange
    }

    fun dismissDialog() {
        dialog.value = null
    }

    private data class ReportEntries(
        val inflation: InflationSummary,
        val projection: ProjectionSummary,
        val compare: CompareSummary,
        val unusual: UnusualSummary,
    )

    private data class Inputs(
        val period: InsightsPeriod,
        val groupBy: GroupBy,
        val monthlyRange: MonthlyTotalsRange,
        val firstSpentOn: LocalDate?,
        val selectedMonths: List<YearMonth>,
    )
}
