package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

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

    private val data =
        combine(period, groupBy, monthlyRange, firstSpentOn, ::Inputs).flatMapLatest { inputs ->
            val period = inputs.period
            val groupBy = inputs.groupBy
            val range = period.resolve(today, inputs.firstSpentOn)
            val from = checkNotNull(range.from)
            val to = checkNotNull(range.to)
            combine(
                reports.overview(from, to, today, groupBy),
                reports.analyzeSpending(range),
                year,
                currency.mainCurrency(),
            ) { overview, report, year, main ->
                val window = Window(from, to)
                val format = main.format()
                InsightsState(
                    loading = false,
                    range = period.range,
                    from = from,
                    to = minOf(to, today).coerceAtLeast(from),
                    groupBy = groupBy,
                    empty = year.monthly.isEmpty() && overview.count == 0L,
                    overview = overviewUi(overview, report, year, groupBy, window, today, format),
                    categories = groupRows(report, groupBy, window, format),
                    trends = trendsUi(report, year, inputs.monthlyRange, window, today),
                    days = daysUi(report, window, format),
                )
            }
        }

    val state: StateFlow<InsightsState> =
        combine(data, tab, dialog) { data, tab, dialog -> data.copy(tab = tab, dialog = dialog) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(InsightsConstants.STOP_TIMEOUT_MILLIS),
                InsightsState(),
            )

    fun selectTab(next: InsightsTab) {
        savedState[InsightsConstants.TAB_STATE_KEY] = next
    }

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            dialog.value = InsightsDialog.CustomRange
            return
        }
        viewModelScope.launch { preferences.setInsightsPeriod(InsightsPeriod(range)) }
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        dialog.value = null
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
    )
}
