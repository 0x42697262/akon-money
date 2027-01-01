package com.wineff.akonmoney.ui.feature.settings

import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.UnusualDayRule
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogEvent
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val SYNTHETIC_LOG_FAILURE = "synthetic log failure"

private const val WIDE_WINDOW = 30

class SettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val preferences = FakePreferencesRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused settings write reports a save failure instead of crashing`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setBreakdownGroupBy(groupBy: GroupBy): Unit =
                    throw DomainError.Storage(SYNTHETIC_LOG_FAILURE)
            }
        val viewModel = SettingsViewModel(refusing, FakeCurrencyRepository(), FakeTagRepository())
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setBreakdownGroupBy(GroupBy.Category)
            advanceUntilIdle()
            assertEquals(SettingsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `a core error shows the error state and retry loads the settings again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : PreferencesRepository by preferences {
                override fun preferences(): Flow<Preferences> = failure.guard(preferences.preferences())
            }
        val viewModel = SettingsViewModel(guarded, FakeCurrencyRepository(), FakeTagRepository())
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private val currency = FakeCurrencyRepository()
    private val tags = FakeTagRepository()

    private fun TestScope.started(scenarios: ScenariosRepository? = null): SettingsViewModel {
        val viewModel = SettingsViewModel(preferences, currency, tags, scenarios)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the momentum summary counts only left-out tags that still exist, like the chips`() = runTest(dispatcher) {
        tags.items.value = listOf(RENT_TAG)
        preferences.setMomentumSettings(MomentumSettings(excludedTagIds = listOf(RENT_TAG.id, BILLS_TAG.id)))
        val viewModel = started()

        assertEquals(MomentumRow(amount = null, leftOut = 1), viewModel.state.value.momentum)
    }

    @Test
    fun `the impulse summary reads default tags until ids are saved and counts only live ones`() = runTest(dispatcher) {
        tags.items.value = listOf(RENT_TAG)
        val viewModel = started()
        assertEquals(ImpulseRow(amount = null, tags = null), viewModel.state.value.impulse)

        preferences.setImpulseSettings(ImpulseSettings(15_000L, "PHP", listOf(RENT_TAG.id, BILLS_TAG.id)))
        advanceUntilIdle()
        assertEquals(ImpulseRow(amount = "₱150", tags = 1), viewModel.state.value.impulse)

        tags.items.value = emptyList()
        currency.main.value = USD
        advanceUntilIdle()
        assertEquals(ImpulseRow(amount = null, tags = null), viewModel.state.value.impulse)
    }

    @Test
    fun `the scenarios summary shows the saved growth and the goal only in its currency`() = runTest(dispatcher) {
        val viewModel = started(scenarios = FakeScenariosRules())
        assertEquals(ScenariosRow(rate = null, years = null, goal = null), viewModel.state.value.scenarios)

        preferences.setScenariosSettings(ScenariosSettings(650, 20, 20_000_000L, null, "PHP"))
        advanceUntilIdle()
        assertEquals(ScenariosRow(rate = "6.5%", years = 20, goal = "₱200,000"), viewModel.state.value.scenarios)

        currency.main.value = USD
        advanceUntilIdle()
        assertEquals(ScenariosRow(rate = "6.5%", years = 20, goal = null), viewModel.state.value.scenarios)
    }

    @Test
    fun `stored growth and years outside the rules read as the defaults`() = runTest(dispatcher) {
        val viewModel = started(scenarios = FakeScenariosRules())
        preferences.setScenariosSettings(ScenariosSettings(5_000, 7, null, null, null))
        advanceUntilIdle()
        assertEquals(ScenariosRow(rate = null, years = null, goal = null), viewModel.state.value.scenarios)
    }

    @Test
    fun `the state carries the momentum settings and the main currency for its summary`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(PHP, viewModel.state.value.mainCurrency)
        assertEquals(MomentumRow(amount = null, leftOut = 0), viewModel.state.value.momentum)

        preferences.setMomentumSettings(MomentumSettings(250_000L, "PHP", listOf(36L, 37L, 36L)))
        advanceUntilIdle()
        assertEquals(MomentumRow(amount = "₱2,500", leftOut = 2), viewModel.state.value.momentum)

        currency.main.value = USD
        advanceUntilIdle()
        assertEquals(MomentumRow(amount = null, leftOut = 2), viewModel.state.value.momentum)
    }

    @Test
    fun `appearance changes write the theme preferences`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(ThemeSelection.Preset(ThemePreset.Default), viewModel.state.value.theme)

        viewModel.setThemeMode(ThemeMode.Dark)
        viewModel.setTheme(ThemeSelection.Dynamic)
        advanceUntilIdle()
        assertEquals(ThemeSelection.Dynamic, viewModel.state.value.theme)

        viewModel.setTheme(ThemeSelection.Preset(ThemePreset.Nord))
        viewModel.setPureBlack(true)
        advanceUntilIdle()
        val prefs = viewModel.state.value.preferences
        assertEquals(ThemeMode.Dark, prefs.themeMode)
        assertEquals(ThemePreset.Nord, prefs.themePreset)
        assertFalse(prefs.dynamicColor)
        assertTrue(prefs.pureBlack)
    }

    @Test
    fun `general writes the chart bar tap mode`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(ChartSelectMode.Multi, viewModel.state.value.preferences.chartSelectMode)
        viewModel.setChartSelectMode(ChartSelectMode.Tri)
        advanceUntilIdle()
        assertEquals(ChartSelectMode.Tri, viewModel.state.value.preferences.chartSelectMode)
    }

    @Test
    fun `general writes what the Add button opens`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(AddButtonStyle.Sheet, viewModel.state.value.preferences.addButtonStyle)
        viewModel.setAddButtonStyle(AddButtonStyle.SpeedDial)
        advanceUntilIdle()
        assertEquals(AddButtonStyle.SpeedDial, viewModel.state.value.preferences.addButtonStyle)
    }

    @Test
    fun `the tags page takes how many expenses make a payee's usual tags from the core`() = runTest(dispatcher) {
        val viewModel = SettingsViewModel(preferences, currency, FakeTagRepository(window = WIDE_WINDOW))
        assertEquals(WIDE_WINDOW, viewModel.state.value.payeeUsualWindow)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(WIDE_WINDOW, viewModel.state.value.payeeUsualWindow)
    }

    @Test
    fun `tags writes what a payee's history suggests`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(PayeeTagMode.UsualTags, viewModel.state.value.preferences.payeeTagMode)
        viewModel.setPayeeTagMode(PayeeTagMode.MostCommonSet)
        advanceUntilIdle()
        assertEquals(PayeeTagMode.MostCommonSet, viewModel.state.value.preferences.payeeTagMode)
    }

    @Test
    fun `general writes the breakdown grouping`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(GroupBy.Tag, viewModel.state.value.preferences.breakdownGroupBy)
        viewModel.setBreakdownGroupBy(GroupBy.Category)
        advanceUntilIdle()
        assertEquals(GroupBy.Category, viewModel.state.value.preferences.breakdownGroupBy)
    }

    @Test
    fun `general writes the repeat label`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(RepeatLabel.FirstTag, viewModel.state.value.preferences.repeatLabel)
        viewModel.setRepeatLabel(RepeatLabel.Note)
        advanceUntilIdle()
        assertEquals(RepeatLabel.Note, viewModel.state.value.preferences.repeatLabel)
    }

    @Test
    fun `general writes the row style, tag icons, empty note text and header tap settings`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setRowStyle(RowStyle.NotesFirst)
        viewModel.setTagIconsMode(TagIconsMode.Both)
        viewModel.setEmptyNoteMode(EmptyNoteMode.Custom)
        viewModel.setEmptyNoteText("x".repeat(70))
        viewModel.setHeaderTapFilter(false)
        advanceUntilIdle()
        val prefs = viewModel.state.value.preferences
        assertEquals(RowStyle.NotesFirst, prefs.rowStyle)
        assertEquals(TagIconsMode.Both, prefs.tagIconsMode)
        assertEquals(EmptyNoteMode.Custom, prefs.emptyNoteMode)
        assertEquals("x".repeat(64), prefs.emptyNoteText)
        assertFalse(prefs.headerTapFilter)
    }

    @Test
    fun `start pages offer a fixed page or the last viewed one`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(StartChoice.Page(HomePage.Pace), viewModel.state.value.homeStart)

        viewModel.setHomeStart(StartChoice.LastViewed)
        viewModel.setHistoryStart(StartChoice.Page(HistoryPage.Months))
        advanceUntilIdle()
        assertEquals(StartChoice.LastViewed, viewModel.state.value.homeStart)
        assertEquals(StartChoice.Page(HistoryPage.Months), viewModel.state.value.historyStart)

        viewModel.setHomeStart(StartChoice.Page(HomePage.Calendar))
        viewModel.setHistoryStart(StartChoice.LastViewed)
        advanceUntilIdle()
        assertEquals(StartChoice.Page(HomePage.Calendar), viewModel.state.value.homeStart)
        assertEquals(StartChoice.LastViewed, viewModel.state.value.historyStart)
    }

    @Test
    fun `general and tag settings write their preferences`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setWeekStart(WeekStart.Sunday)
        viewModel.setShowTransactionIds(true)
        viewModel.setUnusualDayFactor(4.0)
        viewModel.setUnusualDayMax(0)
        viewModel.setModifiableTagIds(true)
        viewModel.setMostUsedTagCount(12)
        advanceUntilIdle()

        val prefs = viewModel.state.value.preferences
        assertEquals(WeekStart.Sunday, prefs.weekStart)
        assertTrue(prefs.showTransactionIds)
        assertEquals(UnusualDayRule(4.0, 0), prefs.unusualDays)
        assertTrue(prefs.modifiableTagIds)
        assertEquals(12, prefs.mostUsedTagCount)
    }

    @Test
    fun `insights monthly totals can follow the period`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(MonthlyTotalsRange.LastTwelveMonths, viewModel.state.value.preferences.insightsMonthlyRange)

        viewModel.setInsightsMonthlyRange(MonthlyTotalsRange.SelectedPeriod)
        advanceUntilIdle()

        assertEquals(MonthlyTotalsRange.SelectedPeriod, viewModel.state.value.preferences.insightsMonthlyRange)
    }

    @Test
    fun `swipe to delete can change direction or turn off`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(SwipeDelete.Left, viewModel.state.value.preferences.swipeDelete)

        viewModel.setSwipeDelete(SwipeDelete.Right)
        advanceUntilIdle()
        assertEquals(SwipeDelete.Right, viewModel.state.value.preferences.swipeDelete)

        viewModel.setSwipeDelete(SwipeDelete.Off)
        advanceUntilIdle()
        assertEquals(SwipeDelete.Off, viewModel.state.value.preferences.swipeDelete)
    }

    @Test
    fun `option lists match the documented choices`() {
        assertEquals(listOf(2.0, 3.0, 4.0), SettingsConstants.UNUSUAL_FACTORS)
        assertEquals(listOf(0, 1, 2, 3, 5), SettingsConstants.UNUSUAL_MAX_PER_MONTH)
        assertEquals(listOf(4, 6, 8, 10, 12), SettingsConstants.MOST_USED_COUNTS)
    }
}

class AdvancedViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused logging switch reports the failure instead of swallowing it`() = runTest(dispatcher) {
        val log = FakeDebugLog()
        val refusing =
            object : DebugLogRepository by log {
                override suspend fun setEnabled(enabled: Boolean): Unit =
                    throw DomainError.Storage(SYNTHETIC_LOG_FAILURE)
            }
        val viewModel = AdvancedViewModel(FakeBackup(DbStats(1_258_291, 2_814, 48, 7)), refusing)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setLogging(true)
            advanceUntilIdle()
            assertEquals(DebugLogEvent.Failed, awaitItem())
        }
        assertEquals(false, viewModel.state.value.log?.enabled)
    }

    @Test
    fun `a core error on advanced shows the error state and retry loads it again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val backup = FakeBackup(DbStats(1_258_291, 2_814, 48, 7))
        val guarded =
            object : BackupRepository by backup {
                override fun stats(): Flow<DbStats> = failure.guard(backup.stats())
            }
        val viewModel = AdvancedViewModel(guarded, FakeDebugLog())
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `a failing debug log shows the error state and retry loads it again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val log = FakeDebugLog(listOf("a"))
        val guarded =
            object : DebugLogRepository by log {
                override fun lines(): Flow<List<String>> = failure.guard(log.lines())
            }
        val viewModel = DebugLogViewModel(guarded)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(listOf("a"), viewModel.state.value.lines)
    }

    @Test
    fun `advanced shows database info and toggles logging`() = runTest(dispatcher) {
        val log = FakeDebugLog()
        val viewModel = AdvancedViewModel(FakeBackup(DbStats(1_258_291, 2_814, 48, 7)), log)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(DbStats(1_258_291, 2_814, 48, 7), viewModel.state.value.stats)
        assertEquals(false, viewModel.state.value.log?.enabled)

        viewModel.setLogging(true)
        advanceUntilIdle()
        assertEquals(true, viewModel.state.value.log?.enabled)
        assertEquals(1, viewModel.state.value.log?.entries)
    }

    @Test
    fun `the viewer lists lines, exports and clears after confirmation`() = runTest(dispatcher) {
        val log = FakeDebugLog(listOf("a", "b"), enabled = true)
        val viewModel = DebugLogViewModel(log)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(listOf("a", "b"), viewModel.state.value.lines)

        viewModel.events.test {
            viewModel.export("content://out")
            assertEquals(DebugLogEvent.Exported, awaitItem())
            assertEquals(listOf<FileLocation>(FileLocation.Document("content://out")), log.exports)

            log.failExport = true
            viewModel.export("content://out")
            assertEquals(DebugLogEvent.Failed, awaitItem())

            viewModel.askClear()
            advanceUntilIdle()
            assertTrue(viewModel.state.value.confirmClear)
            viewModel.dismissClear()
            advanceUntilIdle()
            assertEquals(2, viewModel.state.value.lines.size)

            viewModel.askClear()
            viewModel.confirmClear()
            assertEquals(DebugLogEvent.Cleared, awaitItem())
            assertFalse(viewModel.state.value.confirmClear)
            assertTrue(viewModel.state.value.lines.isEmpty())
        }
    }
}
