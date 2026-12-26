package com.wineff.akonmoney.ui.feature.home

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

class HomeViewModel(
    private val savedState: SavedStateHandle,
    private val expenses: ExpenseRepository,
    private val reports: ReportRepository,
    private val preferences: PreferencesRepository,
    currency: CurrencyRepository,
    private val backup: BackupRepository,
    private val clock: Clock,
    private val sync: SyncRepository? = null,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val currentMonth: YearMonth = YearMonth.from(today)
    private val calendarMonth =
        savedState
            .getStateFlow(HomeConstants.CALENDAR_MONTH_STATE_KEY, currentMonth.toString())
            .map { runCatching { YearMonth.parse(it) }.getOrDefault(currentMonth) }
            .distinctUntilChanged()
    private val selectedDay =
        savedState.getStateFlow(HomeConstants.SELECTED_DAY_STATE_KEY, today.toString()).map { saved ->
            saved.takeIf { it != HomeConstants.NO_DAY }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        }
    private val transient = MutableStateFlow(Transient())
    private val eventChannel = Channel<HomeEvent>(Channel.BUFFERED)
    private val loadRetry = LoadRetry()

    val events: Flow<HomeEvent> = eventChannel.receiveAsFlow()

    private val prefs = preferences.preferences()
    private val mainCurrency = currency.mainCurrency()
    private val hasExpenses = expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total > 0 }
    private val currentMonthExpenses = expensesIn(currentMonth)
    private val groupOverride = MutableStateFlow<GroupBy?>(null)
    private val groupBy =
        combine(prefs.map { it.breakdownGroupBy }, groupOverride) { saved, picked -> picked ?: saved }
            .distinctUntilChanged()
    private val groupedOverview =
        groupBy.flatMapLatest { group ->
            reports.overview(currentMonth.atDay(1), today, today, group).map { group to it }
        }
    private val calendarExpenses =
        calendarMonth.flatMapLatest { month ->
            val monthExpenses = if (month == currentMonth) currentMonthExpenses else expensesIn(month)
            val summaries = expenses.daySummaries(ExpenseQuery(range = monthRange(month)))
            val neighbors =
                combine(
                    expenses.daySummaries(ExpenseQuery(range = monthRange(month.minusMonths(1)))),
                    expenses.daySummaries(ExpenseQuery(range = monthRange(month.plusMonths(1)))),
                    ::Pair,
                )
            combine(monthExpenses, summaries, neighbors) { list, days, around ->
                CalendarData(month, list, days, around)
            }
        }

    private val base =
        combine(hasExpenses, prefs, mainCurrency) { has, preferences, main -> Base(has, preferences, main) }
    private val pace = combine(reports.monthPace(today), currentMonthExpenses, ::Pair)
    private val calendar = combine(calendarExpenses, selectedDay, ::Pair)

    val state: StateFlow<HomeState> =
        combine(base, pace, groupedOverview, calendar, transient) { base, pace, grouped, calendar, transient ->
            val (monthPace, monthExpenses) = pace
            val (group, overview) = grouped
            val (calendarData, selected) = calendar
            val main = base.currency
            val zone = clock.zone
            val todayItems = todayLine(monthExpenses, today, zone)
            val biggest = monthExpenses.filter { it.isSpending }.maxByOrNull { it.mainAmountMinor }?.toItem(zone)
            HomeState(
                today = today,
                load = if (base.hasExpenses) LoadState.Content else LoadState.Empty,
                startPage = base.preferences.homeOpensOn,
                showTransactionIds = base.preferences.showTransactionIds,
                pace = paceSummary(monthPace, main),
                whereItWent = whereItWent(overview, main),
                todayExpenses = todayItems,
                todayTotal = todayTotal(monthExpenses, today, main),
                breakdown = breakdown(overview, group, biggest, main),
                calendar =
                calendarMonth(
                    month = calendarData.month,
                    today = today,
                    expenses = calendarData.expenses,
                    summaries = calendarData.summaries,
                    selectedDay = selected,
                    currency = main,
                    zone = zone,
                    preferences = base.preferences,
                    neighbors = calendarData.neighbors,
                ),
                restoring = transient.restoring,
                dialog = transient.dialog,
            )
        }.recoverLoad(loadRetry) { HomeState(today = today, load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(HomeConstants.STOP_TIMEOUT_MILLIS),
                HomeState(today = today),
            )

    fun onPageShown(page: HomePage) {
        viewModelScope.launch {
            try {
                val current = prefs.first()
                if (current.homeStartLastViewed && current.homeLastPage != page) preferences.setHomeLastPage(page)
            } catch (error: DomainError) {
                eventChannel.send(HomeEvent.SaveFailed(error.code))
            }
        }
    }

    fun retry() = loadRetry.retry()

    fun setGroupBy(groupBy: GroupBy) {
        groupOverride.value = groupBy
    }

    private suspend fun signedInToSync(): Boolean =
        sync?.status()?.first()?.state in setOf(SyncState.SignedIn, SyncState.Resuming, SyncState.IdentityUnknown)

    fun previousMonth() = showMonth(shownMonth().minusMonths(1))

    fun nextMonth() = showMonth(shownMonth().plusMonths(1))

    fun selectDay(day: LocalDate) {
        savedState[HomeConstants.SELECTED_DAY_STATE_KEY] = day.toString()
    }

    fun onBackupPicked(uri: String) {
        viewModelScope.launch {
            transient.update { it.copy(restoring = true) }
            try {
                val summary = backup.validate(FileLocation.Document(uri))
                val dialog = HomeDialog.ConfirmRestore(uri, summary, signedIn = signedInToSync())
                transient.update { it.copy(dialog = dialog) }
            } catch (error: DomainError) {
                eventChannel.send(HomeEvent.Error(error.code))
            } finally {
                transient.update { it.copy(restoring = false) }
            }
        }
    }

    fun confirmRestore() {
        val dialog = transient.value.dialog as? HomeDialog.ConfirmRestore ?: return
        transient.update { it.copy(dialog = null, restoring = true) }
        viewModelScope.launch {
            try {
                backup.restore(FileLocation.Document(dialog.uri))
                eventChannel.send(HomeEvent.Restored)
            } catch (error: DomainError) {
                eventChannel.send(HomeEvent.Error(error.code))
            } finally {
                transient.update { it.copy(restoring = false) }
            }
        }
    }

    fun dismissDialog() {
        transient.update { it.copy(dialog = null) }
    }

    private fun shownMonth(): YearMonth = savedState.get<String>(HomeConstants.CALENDAR_MONTH_STATE_KEY)?.let {
        runCatching { YearMonth.parse(it) }.getOrNull()
    }
        ?: currentMonth

    private fun showMonth(month: YearMonth) {
        savedState[HomeConstants.CALENDAR_MONTH_STATE_KEY] = month.toString()
        savedState[HomeConstants.SELECTED_DAY_STATE_KEY] =
            if (month == currentMonth) today.toString() else HomeConstants.NO_DAY
    }

    private fun expensesIn(month: YearMonth): Flow<List<Expense>> {
        val query = ExpenseQuery(range = monthRange(month), pageSize = DomainConstants.MAX_PAGE_SIZE)
        return expenses.expenses(query).flatMapLatest { first ->
            val pageSize = first.pageSize.coerceAtLeast(1)
            val pages = ((first.total + pageSize - 1) / pageSize).toInt()
            if (pages <= 1) {
                flowOf(first.items)
            } else {
                combine((1 until pages).map { expenses.expenses(query.copy(page = it)) }) { rest ->
                    first.items + rest.flatMap { it.items }
                }
            }
        }
    }

    private fun monthRange(month: YearMonth) = DateRange(month.atDay(1), month.atEndOfMonth())

    private data class CalendarData(
        val month: YearMonth,
        val expenses: List<Expense>,
        val summaries: List<DaySummary>,
        val neighbors: Pair<List<DaySummary>, List<DaySummary>>,
    )

    private data class Base(val hasExpenses: Boolean, val preferences: Preferences, val currency: Currency)

    private data class Transient(val restoring: Boolean = false, val dialog: HomeDialog? = null)
}
