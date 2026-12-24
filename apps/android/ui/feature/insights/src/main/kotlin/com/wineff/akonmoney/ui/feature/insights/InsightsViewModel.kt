package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.ReportPreviews
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.chart.SavedBarSelection
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.compare.compareSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.impulseSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.inflationSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.momentumSummary
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.projection.projectionSummary
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosSummary
import com.wineff.akonmoney.ui.feature.insights.scenarios.scenariosSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.unusualSummary
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class ReportSources(
    val income: IncomeRepository,
    val previews: ReportPreviewRepository,
    val compare: CompareRepository,
    val tags: TagRepository,
    val momentum: MomentumRepository,
    val impulse: ImpulseRepository,
    val scenarios: ScenariosRepository,
)

private sealed interface PreviewLoad {
    data class Loaded(val previews: ReportPreviews) : PreviewLoad

    data class Failed(val code: ErrorCode) : PreviewLoad
}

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
    private val dialog =
        savedState.getStateFlow<SavedInsightsDialog?>(InsightsConstants.DIALOG_STATE_KEY, null).map { it?.toDialog() }
    private val loadRetry = LoadRetry()
    private val previewRetry = LoadRetry()
    private val compareRetry = LoadRetry()
    private val momentumRetry = LoadRetry()
    private val impulseRetry = LoadRetry()
    private val scenariosRetry = LoadRetry()
    private val eventChannel = Channel<InsightsEvent>(Channel.BUFFERED)

    val events: Flow<InsightsEvent> = eventChannel.receiveAsFlow()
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
                reports.overview(ranges, today, inputs.groupBy),
                reports.analyzeSpending(ranges),
                periodReport,
                year,
                currency.mainCurrency(),
            ) { overview, report, periodReport, year, main ->
                val window = Window(from, to)
                val format = main.format()
                window to InsightsState(
                    load = LoadState.Content,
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
        }.recoverLoad(loadRetry) { Window(today, today) to InsightsState(load = LoadState.Error) }
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS), replay = 1)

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
    private val previews =
        sources.previews
            .previews()
            .map<ReportPreviews, PreviewLoad> { PreviewLoad.Loaded(it) }
            .recoverLoad(previewRetry) { PreviewLoad.Failed(it.code) }
            .shareIn(viewModelScope, SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS), replay = 1)
    private val projectionEntry =
        combine(previews, currency.mainCurrency()) { load, main ->
            when (load) {
                is PreviewLoad.Loaded -> projectionSummary(load.previews.projection, main.format())
                is PreviewLoad.Failed -> ProjectionSummary.Failed(load.code)
            }
        }
    private val compareEntry =
        combine(sources.compare.selection(), sources.tags.tags(), ::compareSummary)
            .recoverLoad(compareRetry) { CompareSummary.Failed(it.code) }
    private val unusualEntry =
        previews.map { load ->
            when (load) {
                is PreviewLoad.Loaded -> unusualSummary(load.previews.unusual, today)
                is PreviewLoad.Failed -> UnusualSummary.Failed(load.code)
            }
        }
    private val momentumOptions =
        combine(
            prefs.map { it.momentum }.distinctUntilChanged(),
            sources.tags.tags().map { tags -> tags.mapTo(HashSet()) { it.id } }.distinctUntilChanged(),
            currency.mainCurrency().distinctUntilChanged(),
        ) { settings, tagIds, main ->
            settings.keepingTags(tagIds).options(main.code)
        }.distinctUntilChanged()
    private val momentumEntry =
        tab
            .filter { it == InsightsTab.Reports }
            .take(1)
            .flatMapLatest {
                momentumOptions
                    .flatMapLatest { options -> sources.momentum.report(DateRange(), options).map(::momentumSummary) }
                    .recoverLoad(momentumRetry) { MomentumSummary.Failed(it.code) }
            }.onStart { emit(MomentumSummary.Loading) }
    private val impulseOptions =
        combine(
            prefs.map { it.impulse }.distinctUntilChanged(),
            sources.tags.tags().map { tags -> tags.mapTo(HashSet()) { it.id } }.distinctUntilChanged(),
            currency.mainCurrency().distinctUntilChanged(),
        ) { settings, tagIds, main ->
            settings.keepingTags(tagIds).options(main.code)
        }.distinctUntilChanged()
    private val impulseEntry =
        tab
            .filter { it == InsightsTab.Reports }
            .take(1)
            .flatMapLatest {
                impulseOptions
                    .flatMapLatest { options ->
                        sources.impulse.report(DateRange(), options).map { impulseSummary(it, today) }
                    }.recoverLoad(impulseRetry) { ImpulseSummary.Failed(it.code) }
            }.onStart { emit(ImpulseSummary.Loading) }
    private val scenariosEntry =
        tab
            .filter { it == InsightsTab.Reports }
            .take(1)
            .flatMapLatest {
                combine(sources.scenarios.report(), currency.mainCurrency().distinctUntilChanged()) { report, main ->
                    scenariosSummary(report, main.format())
                }.recoverLoad(scenariosRetry) { ScenariosSummary.Failed(it.code) }
            }.onStart { emit(ScenariosSummary.Loading) }
    private val reportEntries =
        combine(
            combine(inflation, projectionEntry, compareEntry, ::Triple),
            unusualEntry,
            momentumEntry,
            impulseEntry,
            scenariosEntry,
        ) { (inflation, projection, compare), unusual, momentum, impulse, scenarios ->
            ReportEntries(inflation, projection, compare, unusual, momentum, impulse, scenarios)
        }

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
                momentum = entries.momentum,
                impulse = entries.impulse,
                scenarios = entries.scenarios,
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
        }.recoverLoad(loadRetry) { InsightsState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS),
                InsightsState(),
            )

    fun retry() = loadRetry.retry()

    fun retryReport(report: ReportKind) {
        when (report) {
            ReportKind.Projection, ReportKind.Unusual -> previewRetry.retry()
            ReportKind.CompareTags -> compareRetry.retry()
            ReportKind.Momentum -> momentumRetry.retry()
            ReportKind.Impulse -> impulseRetry.retry()
            ReportKind.Scenarios -> scenariosRetry.retry()
            ReportKind.LifestyleInflation -> Unit
        }
    }

    fun selectMonths(selection: BarSelection) {
        savedState[InsightsConstants.MONTH_STATE_KEY] = selection.takeUnless { it.isEmpty }?.save()
        savedState[InsightsConstants.DAY_STATE_KEY] = null
    }

    fun selectWeekdays(selection: BarSelection) {
        savedState[InsightsConstants.WEEKDAY_STATE_KEY] = selection.takeUnless { it.isEmpty }?.save()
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
            showDialog(InsightsDialog.CustomRange)
            return
        }
        clearSelections()
        saving { preferences.setInsightsPeriod(InsightsPeriod(range)) }
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        showDialog(null)
        clearSelections()
        saving { preferences.setInsightsPeriod(InsightsPeriod(InsightsRange.Custom, minOf(from, to), maxOf(from, to))) }
    }

    fun setGroupBy(next: GroupBy) = saving {
        try {
            if (prefs.first().insightsGroupBy != next) preferences.setInsightsGroupBy(next)
        } catch (_: DomainError.StoredValueMalformed) {
            eventChannel.send(InsightsEvent.FiltersUnreadable(next))
        }
    }

    private fun saving(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(InsightsEvent.SaveFailed(error.code))
            }
        }
    }

    fun askResetFilters(groupBy: GroupBy) {
        if (currentDialog() == null) showDialog(InsightsDialog.ConfirmResetFilters(groupBy))
    }

    fun confirmResetFilters() {
        val pending = currentDialog() as? InsightsDialog.ConfirmResetFilters ?: return
        showDialog(null)
        saving {
            try {
                preferences.setInsightsGroupBy(pending.groupBy)
            } catch (_: DomainError.StoredValueMalformed) {
                preferences.resetInsightsFilter()
                preferences.setInsightsGroupBy(pending.groupBy)
                eventChannel.send(InsightsEvent.FiltersReset)
            }
        }
    }

    fun openCustomRange() = showDialog(InsightsDialog.CustomRange)

    fun dismissDialog() = showDialog(null)

    private fun currentDialog(): InsightsDialog? =
        savedState.get<SavedInsightsDialog>(InsightsConstants.DIALOG_STATE_KEY)?.toDialog()

    private fun showDialog(next: InsightsDialog?) {
        savedState[InsightsConstants.DIALOG_STATE_KEY] = SavedInsightsDialog.of(next)
    }

    private data class ReportEntries(
        val inflation: InflationSummary,
        val projection: ProjectionSummary,
        val compare: CompareSummary,
        val unusual: UnusualSummary,
        val momentum: MomentumSummary,
        val impulse: ImpulseSummary,
        val scenarios: ScenariosSummary,
    )

    private data class Inputs(
        val period: InsightsPeriod,
        val groupBy: GroupBy,
        val monthlyRange: MonthlyTotalsRange,
        val firstSpentOn: LocalDate?,
        val selectedMonths: List<YearMonth>,
    )
}
