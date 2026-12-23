package com.wineff.akonmoney.ui.feature.home

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.UnusualDayRule
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC)

private const val MALFORMED_SETTING = "synthetic malformed setting"

class HomeViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses =
        FakeExpenseRepository(
            listOf(
                expense(1, "2026-11-14", 18_900, "Jollibee lunch", FOOD, time = "12:20:00"),
                expense(2, "2026-11-14", 24_500, "Grab to office", TRANSPORT, time = "08:05:00"),
                expense(3, "2026-11-14", 500_000, "To savings", SAVINGS, time = "09:00:00"),
                expense(4, "2026-11-03", 410_000, "Rent share", FOOD),
                expense(5, "2026-11-08", 349_900, "Headphones", TRANSPORT),
                expense(6, "2026-11-10", 48_000, "Groceries", FOOD),
                expense(7, "2026-10-02", 90_000, "October", FOOD),
            ),
        )
    private val reports = FakeReportRepository()
    private val preferences = FakePreferencesRepository()
    private val backup = FakeBackupRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused last-page write on the start tab reports a save failure instead of crashing`() =
        runTest(dispatcher) {
            preferences.setHomeStartLastViewed()
            val refusing =
                object : PreferencesRepository by preferences {
                    override suspend fun setHomeLastPage(page: HomePage): Unit =
                        throw DomainError.Storage(MALFORMED_SETTING)
                }
            val viewModel =
                HomeViewModel(SavedStateHandle(), expenses, reports, refusing, FakeCurrencyRepository(), backup, CLOCK)
            collecting(viewModel)
            advanceUntilIdle()

            viewModel.events.test {
                viewModel.onPageShown(HomePage.Calendar)
                advanceUntilIdle()
                assertEquals(HomeEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
            }
            assertEquals(LoadState.Content, viewModel.state.value.load)
        }

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeCurrencyRepository()
        val currency =
            object : CurrencyRepository by fake {
                override fun mainCurrency(): Flow<Currency> = failure.guard(fake.mainCurrency())
            }
        val viewModel = HomeViewModel(SavedStateHandle(), expenses, reports, preferences, currency, backup, CLOCK)
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun viewModel(savedState: SavedStateHandle = SavedStateHandle()) =
        HomeViewModel(savedState, expenses, reports, preferences, FakeCurrencyRepository(), backup, CLOCK)

    private suspend fun HomeViewModel.loaded(): HomeState = state.first { it.load != LoadState.Loading }

    private fun TestScope.collecting(viewModel: HomeViewModel) {
        backgroundScope.launch { viewModel.state.collect {} }
    }

    @Test
    fun `pace page shows spent so far, comparison, projection and today's rows`() = runTest(dispatcher) {
        val state = viewModel().loaded()

        val pace = requireNotNull(state.pace)
        assertEquals("₱18,420", pace.spent)
        assertEquals("₱1,440", pace.change)
        assertEquals("+8%", pace.changePercent)
        assertEquals(Trend.Up, pace.trend)
        assertEquals("₱39,471", pace.projected)
        assertEquals("₱36,950", pace.previousTotal)
        assertEquals(YearMonth.of(2026, 10), pace.previousMonth)
        assertEquals(listOf(1L, 2L, 3L).toSet(), state.todayExpenses.map { it.id }.toSet())
        assertEquals("₱434", state.todayTotal)
        assertEquals(listOf("Daily Food", "Transport"), state.whereItWent.slices.map { it.name })
        assertEquals(0f, state.whereItWent.restFraction)
        assertEquals(LoadState.Content, state.load)
        assertEquals(HomePage.Pace, state.startPage)
    }

    @Test
    fun `breakdown starts from its setting, toggles in place and marks new categories`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(breakdownGroupBy = GroupBy.Category)
        val viewModel = viewModel()
        viewModel.state.test {
            var first = awaitItem()
            while (first.load == LoadState.Loading) first = awaitItem()
            val breakdown = requireNotNull(first.breakdown)
            assertEquals(GroupBy.Category, breakdown.groupBy)
            assertEquals(BreakdownChange.Percent("+32%", Trend.Up), breakdown.rows.first().change)
            assertEquals(BreakdownChange.New, breakdown.rows.last().change)
            assertEquals("Rent share", breakdown.biggest?.note)

            viewModel.setGroupBy(GroupBy.Tag)
            var toggled = awaitItem()
            while (toggled.breakdown?.groupBy != GroupBy.Tag) toggled = awaitItem()
            assertEquals(GroupBy.Tag, toggled.breakdown?.groupBy)
            assertEquals(listOf("Daily Food", "Transport"), toggled.breakdown?.rows?.map { it.name })
            assertEquals(BreakdownChange.None, toggled.breakdown?.rows?.last()?.change)
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(Preferences(breakdownGroupBy = GroupBy.Category), preferences.prefs.value)
    }

    @Test
    fun `breakdown groups by tags by default and every visit starts from the setting`() = runTest(dispatcher) {
        val first = viewModel()
        collecting(first)
        assertEquals(GroupBy.Tag, first.loaded().breakdown?.groupBy)
        assertEquals(listOf("Daily Food", "Transport"), first.loaded().breakdown?.rows?.map { it.name })

        first.setGroupBy(GroupBy.Category)
        advanceUntilIdle()
        assertEquals(GroupBy.Category, first.state.value.breakdown?.groupBy)
        assertEquals(GroupBy.Tag, preferences.prefs.value.breakdownGroupBy)

        val second = viewModel()
        collecting(second)
        assertEquals(GroupBy.Tag, second.loaded().breakdown?.groupBy)

        preferences.setBreakdownGroupBy(GroupBy.Category)
        val third = viewModel()
        collecting(third)
        assertEquals(GroupBy.Category, third.loaded().breakdown?.groupBy)
    }

    @Test
    fun `where it went on the pace page groups by tags by default like the breakdown page`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        val state = viewModel.loaded()

        assertEquals(listOf("Daily Food", "Transport"), state.whereItWent.slices.map { it.name })
        assertEquals(listOf("Daily Food", "Transport"), state.breakdown?.rows?.map { it.name })
        assertTrue(GroupBy.Category !in reports.overviewCalls)

        viewModel.setGroupBy(GroupBy.Category)
        advanceUntilIdle()
        assertEquals(
            listOf("Food", "Bills", "Shopping", "Health"),
            viewModel.state.value.whereItWent.slices.map {
                it.name
            },
        )
        assertEquals(GroupBy.Tag, preferences.prefs.value.breakdownGroupBy)

        val again = viewModel()
        collecting(again)
        assertEquals(listOf("Daily Food", "Transport"), again.loaded().whereItWent.slices.map { it.name })
    }

    @Test
    fun `where it went follows the category setting on both pages`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(breakdownGroupBy = GroupBy.Category)
        val state = viewModel().loaded()

        assertEquals(listOf("Food", "Bills", "Shopping", "Health"), state.whereItWent.slices.map { it.name })
        assertTrue(state.whereItWent.restFraction > 0f)
        assertEquals(GroupBy.Category, state.breakdown?.groupBy)
        assertTrue(state.whereItWent.restFraction > 0f)
    }

    @Test
    fun `an old Insights grouping by category does not turn where it went into categories`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(insightsGroupBy = GroupBy.Category)
        val state = viewModel().loaded()

        assertEquals(listOf("Daily Food", "Transport"), state.whereItWent.slices.map { it.name })
        assertEquals(GroupBy.Tag, state.breakdown?.groupBy)
    }

    @Test
    fun `calendar selects a day, excludes transfers and changes month`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(unusualDays = UnusualDayRule(factor = 2.0, maxPerMonth = 2))
        val viewModel = viewModel()
        collecting(viewModel)
        val initial = requireNotNull(viewModel.loaded().calendar)
        assertEquals(YearMonth.of(2026, 11), initial.month)
        assertEquals(LocalDate.of(2026, 11, 14), initial.selectedDay)
        assertEquals(6, initial.leadingBlanks)
        val today = initial.days.first { it.isToday }
        assertEquals("434", today.total)
        val third = initial.days.first { it.date.dayOfMonth == 3 }
        assertEquals("4.1k", third.total)
        assertTrue(third.isHigh)
        assertTrue(initial.days.first { it.date.dayOfMonth == 20 }.isFuture)

        viewModel.selectDay(LocalDate.of(2026, 11, 8))
        advanceUntilIdle()
        val selected = requireNotNull(viewModel.state.value.calendar)
        assertEquals(listOf(5L), selected.selectedExpenses.map { it.id })
        assertEquals("₱3,499", selected.selectedTotal)

        viewModel.previousMonth()
        advanceUntilIdle()
        val october = requireNotNull(viewModel.state.value.calendar)
        assertEquals(YearMonth.of(2026, 10), october.month)
        assertNull(october.selectedDay)
        assertEquals("900", october.days.first { it.date.dayOfMonth == 2 }.total)
    }

    @Test
    fun `calendar carries both neighbor months so the swipe can show them`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        val november = requireNotNull(viewModel.loaded().calendar)

        val october = requireNotNull(november.previous)
        assertEquals(YearMonth.of(2026, 10), october.month)
        assertEquals(3, october.leadingBlanks)
        assertEquals(31, october.days.size)
        assertEquals("900", october.days.first { it.date.dayOfMonth == 2 }.total)
        val december = requireNotNull(november.next)
        assertEquals(YearMonth.of(2026, 12), december.month)
        assertTrue(december.days.all { it.isFuture && it.total == null })

        viewModel.previousMonth()
        advanceUntilIdle()
        val shown = requireNotNull(viewModel.state.value.calendar)
        assertEquals(YearMonth.of(2026, 9), shown.previous?.month)
        assertEquals(YearMonth.of(2026, 11), shown.next?.month)
        assertEquals("4.1k", shown.next?.days?.first { it.date.dayOfMonth == 3 }?.total)
    }

    @Test
    fun `calendar month and selected day come back from saved state`() = runTest(dispatcher) {
        val savedState = SavedStateHandle()
        val first = viewModel(savedState)
        collecting(first)
        first.loaded()
        first.previousMonth()
        first.selectDay(LocalDate.of(2026, 10, 2))
        advanceUntilIdle()

        val restored = viewModel(SavedStateHandle(savedState.keys().associateWith { savedState.get<Any>(it) }))
        collecting(restored)
        advanceUntilIdle()
        val calendar = requireNotNull(restored.loaded().calendar)
        assertEquals(YearMonth.of(2026, 10), calendar.month)
        assertEquals(LocalDate.of(2026, 10, 2), calendar.selectedDay)
        assertEquals(listOf(7L), calendar.selectedExpenses.map { it.id })
    }

    @Test
    fun `empty database shows the first-launch state`() = runTest(dispatcher) {
        expenses.items.value = emptyList()
        val state = viewModel().loaded()
        assertEquals(LoadState.Empty, state.load)
    }

    @Test
    fun `calendar marks unusual everyday days with the configured rule`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        fun high() = requireNotNull(viewModel.state.value.calendar).days.filter { it.isHigh }.map { it.date.dayOfMonth }
        viewModel.loaded()
        assertEquals(emptyList(), high())

        preferences.setUnusualDayFactor(2.0)
        advanceUntilIdle()
        assertEquals(listOf(3), high())

        expenses.recurring.value = setOf(4L)
        advanceUntilIdle()
        assertEquals(listOf(8), high())
        assertEquals(
            "4.1k",
            requireNotNull(viewModel.state.value.calendar).days.first {
                it.date.dayOfMonth == 3
            }.total,
        )

        preferences.setUnusualDayMax(0)
        advanceUntilIdle()
        assertEquals(emptyList(), high())
    }

    @Test
    fun `calendar weeks start on the chosen weekday`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        assertEquals(6, requireNotNull(viewModel.loaded().calendar).leadingBlanks)
        assertEquals(WeekStart.Monday, viewModel.state.value.calendar?.weekStart)

        preferences.setWeekStart(WeekStart.Sunday)
        advanceUntilIdle()
        val sunday = requireNotNull(viewModel.state.value.calendar)
        assertEquals(0, sunday.leadingBlanks)
        assertEquals(WeekStart.Sunday, sunday.weekStart)
    }

    @Test
    fun `last viewed opens the remembered page`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        viewModel.loaded()
        viewModel.onPageShown(HomePage.Calendar)
        advanceUntilIdle()
        assertEquals(HomePage.Pace, preferences.prefs.value.homeLastPage)

        preferences.setHomeStartLastViewed()
        viewModel.onPageShown(HomePage.Breakdown)
        advanceUntilIdle()
        assertEquals(HomePage.Breakdown, preferences.prefs.value.homeLastPage)
        assertEquals(HomePage.Breakdown, viewModel().loaded().startPage)
    }

    @Test
    fun `start page comes from preferences`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(homeStartPage = HomePage.Calendar)
        assertEquals(HomePage.Calendar, viewModel().loaded().startPage)
    }

    @Test
    fun `restore validates, asks once, then restores`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        viewModel.onBackupPicked("content://backup.db")
        advanceUntilIdle()
        assertEquals(HomeDialog.ConfirmRestore("content://backup.db", backup.summary), viewModel.state.value.dialog)
        assertTrue(backup.restored.isEmpty())

        viewModel.events.test {
            viewModel.confirmRestore()
            assertEquals(HomeEvent.Restored, awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertEquals(listOf<FileLocation>(FileLocation.Document("content://backup.db")), backup.restored)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `invalid backup reports an error without a dialog`() = runTest(dispatcher) {
        backup.failValidation = DomainError.Validation(ErrorCode.BackupUnreadable, "not an akon-money backup")
        val viewModel = viewModel()
        collecting(viewModel)
        viewModel.events.test {
            viewModel.onBackupPicked("content://bad.db")
            assertEquals(HomeEvent.Error(ErrorCode.BackupUnreadable), awaitItem())
            cancelAndIgnoreRemainingEvents()
        }
        assertNull(viewModel.state.value.dialog)
    }
}
