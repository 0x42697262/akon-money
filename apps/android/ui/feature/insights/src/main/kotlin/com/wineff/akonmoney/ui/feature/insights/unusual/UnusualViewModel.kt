package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.format
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import java.time.Clock
import java.time.LocalDate
import java.time.format.DateTimeParseException

class UnusualViewModel(
    private val savedState: SavedStateHandle,
    unusual: UnusualRepository,
    tags: TagRepository,
    currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val tab =
        savedState
            .getStateFlow(UnusualConstants.TAB_KEY, UnusualTab.Expenses.name)
            .map { name -> UnusualTab.entries.firstOrNull { it.name == name } ?: UnusualTab.Expenses }
    private val period =
        combine(
            savedState.getStateFlow(UnusualConstants.RANGE_KEY, InsightsRange.All.name),
            savedState.getStateFlow<String?>(UnusualConstants.FROM_KEY, null),
            savedState.getStateFlow<String?>(UnusualConstants.TO_KEY, null),
            ::periodOf,
        ).distinctUntilChanged()
    private val customRange = savedState.getStateFlow(UnusualConstants.DIALOG_KEY, false)

    private val loaded =
        period.flatMapLatest { chosen ->
            val range = unusualRange(chosen, today)
            combine(unusual.report(range), currency.mainCurrency().distinctUntilChanged()) { report, main ->
                Loaded(chosen, range, report, main.format())
            }
        }

    val state: StateFlow<UnusualState> =
        combine(loaded, tags.tags().distinctUntilChanged(), tab, customRange) { loaded, tags, tab, custom ->
            unusualState(loaded, tags, tab, custom)
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(UnusualConstants.STOP_TIMEOUT_MILLIS),
            UnusualState(),
        )

    fun selectTab(next: UnusualTab) {
        savedState[UnusualConstants.TAB_KEY] = next.name
    }

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            savedState[UnusualConstants.DIALOG_KEY] = true
            return
        }
        savedState[UnusualConstants.RANGE_KEY] = range.name
        savedState[UnusualConstants.FROM_KEY] = null
        savedState[UnusualConstants.TO_KEY] = null
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        savedState[UnusualConstants.DIALOG_KEY] = false
        savedState[UnusualConstants.RANGE_KEY] = InsightsRange.Custom.name
        savedState[UnusualConstants.FROM_KEY] = minOf(from, to).toString()
        savedState[UnusualConstants.TO_KEY] = maxOf(from, to).toString()
    }

    fun dismissDialog() {
        savedState[UnusualConstants.DIALOG_KEY] = false
    }

    private class Loaded(
        val period: InsightsPeriod,
        val range: DateRange,
        val report: UnusualSpending,
        val format: CurrencyFormat,
    )

    private fun unusualState(loaded: Loaded, tags: List<Tag>, tab: UnusualTab, custom: Boolean): UnusualState {
        val report = loaded.report
        return UnusualState(
            loading = false,
            tab = tab,
            period = loaded.period,
            from = loaded.range.from ?: report.first,
            to = loaded.range.to ?: report.last,
            empty = report.transactionCount == 0L,
            expenses = unusualRows(report, tags, loaded.format),
            flagged = report.expenses.size,
            rates = rateChart(report),
            heatmap = heatmap(report, tags),
            spikes = spikeRows(report, tags, loaded.format),
            spikeCount = report.spikes.size,
            returns = returnLanes(report, tags),
            dialog = if (custom) UnusualDialog.CustomRange else null,
        )
    }
}

private fun dateOrNull(text: String?): LocalDate? = text?.let {
    try {
        LocalDate.parse(it)
    } catch (_: DateTimeParseException) {
        null
    }
}

private fun periodOf(range: String, from: String?, to: String?): InsightsPeriod {
    val chosen = InsightsRange.entries.firstOrNull { it.name == range } ?: InsightsRange.All
    return if (chosen == InsightsRange.Custom) {
        InsightsPeriod(chosen, dateOrNull(from), dateOrNull(to))
    } else {
        InsightsPeriod(chosen)
    }
}
