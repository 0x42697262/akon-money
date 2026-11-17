package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.ui.core.format.format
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

private val WEEKDAYS = DayOfWeek.MONDAY.value..DayOfWeek.SUNDAY.value

class InsightsViewModel(
    private val savedState: SavedStateHandle,
    private val reports: ReportRepository,
    private val preferences: PreferencesRepository,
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
    private val selectedMonth =
        savedState.getStateFlow<String?>(InsightsConstants.MONTH_STATE_KEY, null).map { it?.let(::monthOrNull) }
    private val selectedWeekday =
        savedState.getStateFlow<Int?>(InsightsConstants.WEEKDAY_STATE_KEY, null).map { it?.let(DayOfWeek::of) }
    private val selectedDay =
        savedState.getStateFlow<String?>(InsightsConstants.DAY_STATE_KEY, null).map { it?.let(::dateOrNull) }

    private val data =
        combine(period, groupBy, monthlyRange, firstSpentOn, selectedMonth, ::Inputs).flatMapLatest { inputs ->
            val periodRange = inputs.period.resolve(today, inputs.firstSpentOn)
            val month = inputs.selectedMonth
            val range = month?.let { DateRange(it.atDay(1), it.atEndOfMonth()) } ?: periodRange
            val from = checkNotNull(range.from)
            val to = checkNotNull(range.to)
            val report = reports.analyzeSpending(range)
            val periodReport = if (month == null) flowOf(null) else reports.analyzeSpending(periodRange)
            combine(
                reports.overview(from, to, today, inputs.groupBy),
                report,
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
                    empty = year.monthly.isEmpty() && overview.count == 0L && month == null,
                    overview = overviewUi(overview, report, year, inputs.groupBy, window, today, format),
                    categories = groupRows(report, inputs.groupBy, window, format),
                    trends =
                    trendsUi(report, year, inputs.monthlyRange, window, today, format, periodReport ?: report),
                    days = daysUi(report, window, format),
                    selectedMonth = month,
                )
            }
        }.shareIn(viewModelScope, SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS), replay = 1)

    private val weekdayLists =
        combine(data, selectedWeekday, currency.mainCurrency(), ::Triple).flatMapLatest { (loaded, weekday, main) ->
            val window = loaded.first
            if (weekday == null) {
                flowOf(null)
            } else {
                reports.drillDown(DrillFilter.Weekday(weekday), window.from, window.to, today).map {
                    weekdayLists(it, main.format())
                }
            }
        }

    val state: StateFlow<InsightsState> =
        combine(data, weekdayLists, selectedWeekday, selectedDay, combine(tab, dialog, ::Pair)) {
                (_, data),
                lists,
                weekday,
                day,
                (tab, dialog),
            ->
            data.copy(
                tab = tab,
                dialog = dialog,
                selectedWeekday = weekday,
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

    fun selectMonth(key: String?) {
        savedState[InsightsConstants.MONTH_STATE_KEY] = key?.takeIf { monthOrNull(it) != null }
        savedState[InsightsConstants.DAY_STATE_KEY] = null
    }

    fun selectWeekday(key: String?) {
        val day = key?.toIntOrNull()
        savedState[InsightsConstants.WEEKDAY_STATE_KEY] = day?.takeIf { it in WEEKDAYS }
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

    private data class Inputs(
        val period: InsightsPeriod,
        val groupBy: GroupBy,
        val monthlyRange: MonthlyTotalsRange,
        val firstSpentOn: LocalDate?,
        val selectedMonth: YearMonth?,
    )
}
