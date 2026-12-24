package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.Highlight
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.COMPARE_TAGS
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.SNACKS
import com.wineff.akonmoney.ui.feature.insights.impulse.EMPTY_IMPULSE
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.SAMPLE_IMPULSE
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationHeadline
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.SpendingChange
import com.wineff.akonmoney.ui.feature.insights.inflation.SpendingTrend
import com.wineff.akonmoney.ui.feature.insights.momentum.EMPTY_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.NOT_ENOUGH_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.momentum.NO_BIG_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.momentum.RENT
import com.wineff.akonmoney.ui.feature.insights.momentum.SAMPLE_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.projection.projectionData
import com.wineff.akonmoney.ui.feature.insights.scenarios.EMPTY_SCENARIOS
import com.wineff.akonmoney.ui.feature.insights.scenarios.FakeScenariosRepository
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.SAMPLE_UNUSUAL
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private val NOV_1: LocalDate = LocalDate.parse("2026-11-01")
private val NOV_30: LocalDate = LocalDate.parse("2026-11-30")
private val TODAY: LocalDate = LocalDate.parse("2026-11-14")
private val OCT_1: LocalDate = LocalDate.parse("2026-10-01")
private val OCT_31: LocalDate = LocalDate.parse("2026-10-31")
private val SEP_1: LocalDate = LocalDate.parse("2026-09-01")
private val SEP_30: LocalDate = LocalDate.parse("2026-09-30")
private val DEC_1_2025: LocalDate = LocalDate.parse("2025-12-01")

private const val MALFORMED_SETTING = "synthetic malformed setting"
private const val STORAGE_FAILURE = "synthetic storage failure"
private const val GONE_TAG_ID = 999L

class InsightsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val reports = FakeReportRepository()
    private val preferences = FakePreferencesRepository()
    private val income = FakeIncomeRepository()
    private val projection = FakeProjectionRepository()
    private val compare = FakeCompareRepository()
    private val tags = FakeTagRepository(COMPARE_TAGS)
    private val unusual = FakeUnusualRepository()
    private val momentum = FakeMomentumRepository(reportOf = { EMPTY_MOMENTUM })
    private val impulse = FakeImpulseRepository(reportOf = { EMPTY_IMPULSE })
    private val scenarios = FakeScenariosRepository()
    private val sources =
        ReportSources(
            income,
            FakeReportPreviewRepository(projection, unusual),
            compare,
            tags,
            momentum,
            impulse,
            scenarios,
        )

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused period write reports a save failure instead of crashing`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setInsightsPeriod(period: InsightsPeriod): Unit =
                    throw DomainError.Storage(MALFORMED_SETTING)
            }
        val viewModel =
            InsightsViewModel(SavedStateHandle(), reports, refusing, sources, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setRange(InsightsRange.LastMonth)
            advanceUntilIdle()
            assertEquals(InsightsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
            viewModel.setCustomRange(NOV_1, NOV_30)
            advanceUntilIdle()
            assertEquals(InsightsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
    }

    @Test
    fun `a refused grouping write keeps the toggle and reports a save failure`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setInsightsGroupBy(groupBy: GroupBy): Unit =
                    throw DomainError.Storage(MALFORMED_SETTING)
            }
        val viewModel =
            InsightsViewModel(SavedStateHandle(), reports, refusing, sources, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setGroupBy(GroupBy.Tag)
            advanceUntilIdle()
            assertEquals(InsightsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(GroupBy.Category, viewModel.state.value.groupBy)
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private class MalformedFilter(private val delegate: FakePreferencesRepository) :
        PreferencesRepository by delegate {
        var malformed = true
        var storageFailing = false
        var resets = 0
        var groupByWrites = 0

        override suspend fun setInsightsGroupBy(groupBy: GroupBy) {
            groupByWrites += 1
            if (storageFailing) throw DomainError.Storage(STORAGE_FAILURE)
            if (malformed) throw DomainError.StoredValueMalformed(MALFORMED_SETTING)
            delegate.setInsightsGroupBy(groupBy)
        }

        override suspend fun resetInsightsFilter() {
            resets += 1
            malformed = false
            delegate.resetInsightsFilter()
        }
    }

    private fun TestScope.malformedFilterViewModel(
        filter: MalformedFilter,
        handle: SavedStateHandle = SavedStateHandle(),
    ): InsightsViewModel {
        val viewModel = InsightsViewModel(handle, reports, filter, sources, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a malformed filter offers a reset, and confirming it resets and lands the grouping`() = runTest(dispatcher) {
        val filter = MalformedFilter(preferences)
        val viewModel = malformedFilterViewModel(filter)

        viewModel.events.test {
            viewModel.setGroupBy(GroupBy.Tag)
            advanceUntilIdle()
            assertEquals(InsightsEvent.FiltersUnreadable(GroupBy.Tag), awaitItem())
            viewModel.askResetFilters(GroupBy.Tag)
            advanceUntilIdle()
            assertEquals(InsightsDialog.ConfirmResetFilters(GroupBy.Tag), viewModel.state.value.dialog)

            viewModel.confirmResetFilters()
            advanceUntilIdle()
            assertEquals(InsightsEvent.FiltersReset, awaitItem())
        }
        assertEquals(1, filter.resets)
        assertEquals(GroupBy.Tag, preferences.prefs.value.insightsGroupBy)
        assertEquals(GroupBy.Tag, viewModel.state.value.groupBy)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `cancelling the filter reset writes nothing`() = runTest(dispatcher) {
        val filter = MalformedFilter(preferences)
        val viewModel = malformedFilterViewModel(filter)
        viewModel.events.test {
            viewModel.setGroupBy(GroupBy.Tag)
            advanceUntilIdle()
            assertEquals(InsightsEvent.FiltersUnreadable(GroupBy.Tag), awaitItem())
        }

        viewModel.askResetFilters(GroupBy.Tag)
        advanceUntilIdle()
        viewModel.dismissDialog()
        viewModel.confirmResetFilters()
        advanceUntilIdle()

        assertEquals(0, filter.resets)
        assertEquals(1, filter.groupByWrites)
        assertEquals(GroupBy.Category, preferences.prefs.value.insightsGroupBy)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a confirmed reset retries first and leaves a filter that became readable alone`() = runTest(dispatcher) {
        val filter = MalformedFilter(preferences)
        val viewModel = malformedFilterViewModel(filter)

        viewModel.events.test {
            viewModel.setGroupBy(GroupBy.Tag)
            advanceUntilIdle()
            assertEquals(InsightsEvent.FiltersUnreadable(GroupBy.Tag), awaitItem())
            viewModel.askResetFilters(GroupBy.Tag)
            advanceUntilIdle()
            filter.malformed = false
            viewModel.confirmResetFilters()
            advanceUntilIdle()
            expectNoEvents()
        }
        assertEquals(0, filter.resets)
        assertEquals(GroupBy.Tag, preferences.prefs.value.insightsGroupBy)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a storage failure on the retry inside a confirmed reset reports a save failure and resets nothing`() =
        runTest(dispatcher) {
            val filter = MalformedFilter(preferences)
            val viewModel = malformedFilterViewModel(filter)

            viewModel.events.test {
                viewModel.setGroupBy(GroupBy.Tag)
                advanceUntilIdle()
                assertEquals(InsightsEvent.FiltersUnreadable(GroupBy.Tag), awaitItem())
                viewModel.askResetFilters(GroupBy.Tag)
                advanceUntilIdle()
                filter.storageFailing = true
                viewModel.confirmResetFilters()
                advanceUntilIdle()
                assertEquals(InsightsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
                expectNoEvents()
            }
            assertEquals(0, filter.resets)
            assertEquals(GroupBy.Category, preferences.prefs.value.insightsGroupBy)
        }

    @Test
    fun `a late Reset tap never replaces an open dialog`() = runTest(dispatcher) {
        val viewModel = malformedFilterViewModel(MalformedFilter(preferences))
        viewModel.openCustomRange()
        advanceUntilIdle()

        viewModel.askResetFilters(GroupBy.Tag)
        advanceUntilIdle()

        assertEquals(InsightsDialog.CustomRange, viewModel.state.value.dialog)
    }

    @Test
    fun `the filter reset confirmation survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = malformedFilterViewModel(MalformedFilter(preferences), handle)
        first.askResetFilters(GroupBy.Tag)
        advanceUntilIdle()

        val restored = malformedFilterViewModel(MalformedFilter(preferences), handle.afterProcessDeath())

        assertEquals(InsightsDialog.ConfirmResetFilters(GroupBy.Tag), restored.state.value.dialog)
    }

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeCurrencyRepository()
        val currency =
            object : CurrencyRepository by fake {
                override fun mainCurrency(): Flow<Currency> = failure.guard(fake.mainCurrency())
            }
        val viewModel = InsightsViewModel(SavedStateHandle(), reports, preferences, sources, currency, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): InsightsViewModel {
        val viewModel =
            InsightsViewModel(
                handle,
                reports,
                preferences,
                ReportSources(
                    income,
                    FakeReportPreviewRepository(projection, unusual),
                    compare,
                    tags,
                    momentum,
                    impulse,
                    scenarios,
                ),
                FakeCurrencyRepository(),
                CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `this month is the default period and every tab gets its data`() = runTest(dispatcher) {
        val state = started().state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(InsightsRange.ThisMonth, state.range)
        assertEquals(NOV_1, state.from)
        assertEquals(TODAY, state.to)
        assertEquals(OverviewCall(NOV_1, NOV_30, GroupBy.Category), reports.overviews.last())
        assertTrue(DateRange(NOV_1, NOV_30) in reports.ranges)
        assertTrue(DateRange(LocalDate.parse("2025-12-01"), TODAY) in reports.ranges)
        val overview = checkNotNull(state.overview)
        assertEquals(listOf("₱18,420", "41", "₱1,316", "₱189"), overview.stats.map { it.value })
        assertEquals(12, overview.lastTwelveMonths.size)
        assertEquals(listOf("2026-11"), overview.lastTwelveMonths.filter { it.highlighted }.map { it.key })
        assertEquals(listOf("Food", "Bills"), state.categories.map { it.name })
        assertEquals(7, state.days?.weekdays?.size)
        assertEquals(14, state.trends?.daily?.size)
        assertEquals(ReportKind.entries, state.reports)
    }

    @Test
    fun `switching the period remembers it and reloads every tab`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setRange(InsightsRange.ThreeMonths)
        advanceUntilIdle()

        assertEquals(InsightsPeriod(InsightsRange.ThreeMonths), preferences.prefs.value.insightsPeriod)
        val state = viewModel.state.value
        assertEquals(InsightsRange.ThreeMonths, state.range)
        assertEquals(LocalDate.parse("2026-09-01"), state.from)
        assertEquals(OverviewCall(LocalDate.parse("2026-09-01"), TODAY, GroupBy.Category), reports.overviews.last())
        assertEquals(
            listOf("2026-09", "2026-10", "2026-11"),
            state.overview?.lastTwelveMonths?.filter { it.highlighted }?.map { it.key },
        )
    }

    @Test
    fun `all runs from the first expense to today without a baseline`() = runTest(dispatcher) {
        val first = LocalDate.parse("2024-03-07")
        reports.firstSpent.value = first
        reports.overviewOf = { call ->
            sampleOverview(call.from, call.to).copy(
                categories = sampleOverview(call.from, call.to).categories.map {
                    it.copy(baselineMinor = null, changePct = null)
                },
                highlights = listOf(Highlight.BiggestDay(LocalDate.parse("2025-06-03"), 911_200, 4)),
            )
        }
        val viewModel = started()
        viewModel.setRange(InsightsRange.All)
        advanceUntilIdle()

        assertEquals(InsightsPeriod(InsightsRange.All), preferences.prefs.value.insightsPeriod)
        val state = viewModel.state.value
        assertEquals(InsightsRange.All, state.range)
        assertEquals(first to TODAY, state.from to state.to)
        assertEquals(OverviewCall(first, TODAY, GroupBy.Category), reports.overviews.last())
        assertTrue(DateRange(first, TODAY) in reports.ranges)
        val overview = checkNotNull(state.overview)
        assertTrue(overview.comparisons.all { it.change == ChangeLabel.None })
        assertEquals(listOf(HighlightItem.BiggestDay::class), overview.highlights.map { it::class })
        val texts = overview.stats.map { it.value } + overview.comparisons.map { it.amount }
        assertTrue(texts.none { "NaN" in it || "Infinity" in it || "∞" in it }, texts.toString())
    }

    @Test
    fun `all on an empty database is just today`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(insightsPeriod = InsightsPeriod(InsightsRange.All))
        reports.overviewOf = { call ->
            sampleOverview(
                call.from,
                call.to,
            ).copy(
                days = 1,
                totalMinor = 0,
                perDayMinor = 0,
                count = 0,
                categories = emptyList(),
                highlights = emptyList(),
            )
        }
        val state = started().state.value

        assertEquals(TODAY to TODAY, state.from to state.to)
        assertEquals(OverviewCall(TODAY, TODAY, GroupBy.Category), reports.overviews.last())
        assertEquals(listOf("₱0", "0", "₱0"), checkNotNull(state.overview).stats.take(3).map { it.value })
    }

    @Test
    fun `money never prints NaN or infinity`() {
        val extremes = listOf(Long.MAX_VALUE, Long.MIN_VALUE, 0L).map { money(it, PHP.format()) }
        assertTrue(extremes.none { text -> listOf("NaN", "Infinity", "∞").any { it in text } })
        assertEquals("₱0", money(0L, PHP.format()))
    }

    @Test
    fun `custom asks for dates first and then stores them`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(InsightsDialog.CustomRange, viewModel.state.value.dialog)
        assertEquals(InsightsPeriod(), preferences.prefs.value.insightsPeriod)

        viewModel.setCustomRange(LocalDate.parse("2026-02-20"), LocalDate.parse("2026-01-10"))
        advanceUntilIdle()
        val state = viewModel.state.value
        assertNull(state.dialog)
        assertEquals(InsightsRange.Custom, state.range)
        assertEquals(LocalDate.parse("2026-01-10") to LocalDate.parse("2026-02-20"), state.from to state.to)
    }

    @Test
    fun `monthly totals show the last twelve months by default whatever the period`() = runTest(dispatcher) {
        reports.reportOf = { range ->
            if (range.from ==
                NOV_1
            ) {
                sampleReport().copy(monthly = sampleReport().monthly.takeLast(1))
            } else {
                sampleReport()
            }
        }
        val state = started().state.value

        val months = checkNotNull(state.trends).months
        assertEquals(12, months.size)
        assertEquals("2025-12", months.first().key)
        assertEquals("2026-11", months.last().key)
        assertEquals(3_010_000.0, months.first { it.key == "2026-06" }.value)
        assertEquals(listOf("2026-11"), months.filter { it.highlighted }.map { it.key })
    }

    @Test
    fun `monthly totals can follow the selected period`() = runTest(dispatcher) {
        reports.reportOf = { range ->
            if (range.from ==
                NOV_1
            ) {
                sampleReport().copy(monthly = sampleReport().monthly.takeLast(1))
            } else {
                sampleReport()
            }
        }
        preferences.prefs.value = Preferences(insightsMonthlyRange = MonthlyTotalsRange.SelectedPeriod)
        val state = started().state.value

        assertEquals(listOf("2026-11"), checkNotNull(state.trends).months.map { it.key })
    }

    @Test
    fun `a remembered period is used on the next visit`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(insightsPeriod = InsightsPeriod(InsightsRange.LastMonth))
        val state = started().state.value
        assertEquals(LocalDate.parse("2026-10-01") to LocalDate.parse("2026-10-31"), state.from to state.to)
    }

    @Test
    fun `the category and tag toggle is stored in the shared group-by preference`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setGroupBy(GroupBy.Tag)
        advanceUntilIdle()

        assertEquals(GroupBy.Tag, preferences.prefs.value.insightsGroupBy)
        val state = viewModel.state.value
        assertEquals(GroupBy.Tag, state.groupBy)
        assertEquals(GroupBy.Tag, reports.overviews.last().groupBy)
        assertEquals(listOf("Daily Food", "Grocery"), state.categories.map { it.name })
        val food = state.categories.first()
        assertEquals(100, food.presence)
        assertEquals(ChangeLabel.Percent("+10%", Trend.Up), food.growth)
    }

    @Test
    fun `highlights map to text arguments and to the screen that explains them`() = runTest(dispatcher) {
        val highlights = checkNotNull(started().state.value.overview).highlights

        val above = assertIs<HighlightItem.Above>(highlights[0])
        assertEquals("Food" to 32, above.name to above.percent)
        assertEquals(drillTarget(InsightDrillKind.Category, "Food"), above.target)
        val day = assertIs<HighlightItem.BiggestDay>(highlights[1])
        assertEquals(Triple(LocalDate.parse("2026-11-03"), "₱4,112", 3), Triple(day.date, day.total, day.count))
        assertEquals(
            InsightTarget.History(
                HistorySeed(from = LocalDate.parse("2026-11-03"), to = LocalDate.parse("2026-11-03")),
            ),
            day.target,
        )
        val below = assertIs<HighlightItem.Below>(highlights[2])
        assertEquals("Health" to 24, below.name to below.percent)
    }

    @Test
    fun `every row drills down to the right route`() = runTest(dispatcher) {
        val state = started().state.value
        val overview = checkNotNull(state.overview)

        val food = overview.comparisons.first { it.key == "Food" }
        assertEquals(ChangeLabel.Percent("+32%", Trend.Up), food.change)
        assertEquals(Route.InsightDetail(drill(InsightDrillKind.Category, "Food")), routeOf(food.target))
        assertEquals(ChangeLabel.New, overview.comparisons.first { it.key == "Travel" }.change)
        val days = checkNotNull(state.days)
        assertEquals(listOf("Small", "Medium", "Large", "Major"), days.tiers.map { it.key })
        assertEquals(drillTarget(InsightDrillKind.Tier, "Medium"), days.tiers[1].target)
        assertEquals(
            Route.HistoryFiltered(
                HistorySeed(from = LocalDate.parse("2026-11-03"), to = LocalDate.parse("2026-11-03")),
            ),
            routeOf(days.topTransactions.single().target),
        )
        assertEquals(
            Route.HistoryFiltered(
                HistorySeed(from = LocalDate.parse("2026-10-12"), to = LocalDate.parse("2026-10-20")),
            ),
            routeOf(checkNotNull(days.longestStreak).target),
        )
        assertEquals(drillTarget(InsightDrillKind.Category, "Bills"), state.categories[1].target)
    }

    @Test
    fun `selecting a month bar switches the stats and lists to that month in place`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.selectMonths(BarSelection(included = setOf("2026-10")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(YearMonth.of(2026, 10)), state.selectedMonths)
        assertEquals(OCT_1 to OCT_31, state.from to state.to)
        assertEquals(OverviewCall(OCT_1, OCT_31, GroupBy.Category), reports.overviews.last())
        assertTrue(DateRange(OCT_1, OCT_31) in reports.ranges)
        assertEquals(InsightsRange.ThisMonth, state.range)
        assertEquals(InsightsPeriod(), preferences.prefs.value.insightsPeriod)
        val months = checkNotNull(state.overview).lastTwelveMonths
        assertEquals(12, months.size)
        assertEquals("2026-11", months.last().key)
        assertEquals(listOf(YearMonth.of(2026, 10)), started(handle).state.value.selectedMonths)

        viewModel.selectMonths(BarSelection())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.selectedMonths.isEmpty())
        assertEquals(NOV_1 to TODAY, viewModel.state.value.from to viewModel.state.value.to)
    }

    @Test
    fun `a selected month keeps the selected period's monthly bars and a new period clears it`() = runTest(dispatcher) {
        reports.reportOf = { range ->
            when (range.from) {
                LocalDate.parse("2026-09-01") -> sampleReport().copy(monthly = sampleReport().monthly.takeLast(3))
                OCT_1 -> sampleReport().copy(monthly = sampleReport().monthly.takeLast(1))
                else -> sampleReport()
            }
        }
        preferences.prefs.value =
            Preferences(
                insightsPeriod = InsightsPeriod(InsightsRange.ThreeMonths),
                insightsMonthlyRange = MonthlyTotalsRange.SelectedPeriod,
            )
        val viewModel = started()
        viewModel.selectMonths(BarSelection(included = setOf("2026-10")))
        advanceUntilIdle()
        assertEquals(3, checkNotNull(viewModel.state.value.trends).months.size)
        assertEquals(OCT_1, viewModel.state.value.from)

        viewModel.setRange(InsightsRange.LastMonth)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.selectedMonths.isEmpty())
        assertTrue(viewModel.state.value.monthSelection.isEmpty)
    }

    @Test
    fun `two separate month bars add up the stats and lists of both months`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.selectMonths(BarSelection(included = setOf("2026-09", "2026-11")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(YearMonth.of(2026, 9), YearMonth.of(2026, 11)), state.selectedMonths)
        assertTrue(OverviewCall(SEP_1, SEP_30, GroupBy.Category) in reports.overviews)
        assertTrue(OverviewCall(NOV_1, NOV_30, GroupBy.Category) in reports.overviews)
        val overview = checkNotNull(state.overview)
        assertEquals(
            listOf("₱36,840", "82", "₱1,316", InsightsConstants.UNKNOWN_VALUE),
            overview.stats.map { it.value },
        )
        assertEquals(listOf("₱14,420", "₱10,800", "₱4,260", "₱1,800"), overview.comparisons.map { it.amount })
        assertTrue(overview.comparisons.all { it.change == ChangeLabel.None })
        assertEquals(listOf("₱14,420", "₱10,800"), state.categories.map { it.total })
        assertEquals(SEP_1 to TODAY, state.from to state.to)
        assertEquals(state.selectedMonths, started(handle).state.value.selectedMonths)
    }

    @Test
    fun `next to each other month bars read as one range and excluding a month keeps the rest`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.selectMonths(BarSelection(included = setOf("2026-09", "2026-10")))
        advanceUntilIdle()
        assertEquals(OverviewCall(SEP_1, OCT_31, GroupBy.Category), reports.overviews.last())
        assertEquals("₱18,420", checkNotNull(viewModel.state.value.overview).stats.first().value)

        viewModel.selectMonths(BarSelection(excluded = setOf("2026-11")))
        advanceUntilIdle()
        assertEquals(OverviewCall(DEC_1_2025, OCT_31, GroupBy.Category), reports.overviews.last())
        assertEquals(11, viewModel.state.value.selectedMonths.size)
        assertEquals(setOf("2026-11"), viewModel.state.value.monthSelection.excluded)
    }

    @Test
    fun `two weekday bars combine their top days and expenses`() = runTest(dispatcher) {
        reports.drillOf = { call ->
            val friday = call.filter == DrillFilter.Weekday(DayOfWeek.FRIDAY)
            sampleDrill(call.from, call.to).copy(
                expenses =
                listOf(
                    if (friday) {
                        sampleExpense(7, "2026-11-13", 50_000, "Friday dinner", FOOD_TAG)
                    } else {
                        sampleExpense(8, "2026-11-14", 70_000, "Saturday market", GROCERY_TAG)
                    },
                ),
            )
        }
        val viewModel = started()
        viewModel.selectWeekdays(BarSelection(included = setOf("5", "6")))
        advanceUntilIdle()

        val days = checkNotNull(viewModel.state.value.days)
        assertEquals(listOf(DayOfWeek.FRIDAY, DayOfWeek.SATURDAY), viewModel.state.value.selectedWeekdays)
        assertEquals(listOf("2026-11-14", "2026-11-13"), days.topDays.map { it.key })
        assertEquals(listOf("8", "7"), days.topTransactions.map { it.key })

        viewModel.selectWeekdays(BarSelection(included = setOf("5", "6"), excluded = setOf("6")))
        advanceUntilIdle()
        assertEquals(listOf("7"), checkNotNull(viewModel.state.value.days).topTransactions.map { it.key })
    }

    @Test
    fun `selecting a weekday bar lists that weekday's top days and expenses in place`() = runTest(dispatcher) {
        val viewModel = started()
        val before = checkNotNull(viewModel.state.value.days)
        viewModel.selectWeekdays(BarSelection(included = setOf("5")))
        advanceUntilIdle()

        assertEquals(DrillCall(DrillFilter.Weekday(DayOfWeek.FRIDAY), NOV_1, NOV_30), reports.drills.last())
        val state = viewModel.state.value
        assertEquals(listOf(DayOfWeek.FRIDAY), state.selectedWeekdays)
        val days = checkNotNull(state.days)
        assertEquals(listOf("2026-11-13", "2026-11-14"), days.topDays.map { it.key })
        assertEquals(listOf("2", "3", "1"), days.topTransactions.map { it.key })
        assertEquals(before.weekdays, days.weekdays)

        viewModel.selectWeekdays(BarSelection())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.selectedWeekdays.isEmpty())
        assertEquals(before.topDays, checkNotNull(viewModel.state.value.days).topDays)
    }

    @Test
    fun `a daily point can be selected and cleared and survives in the saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.selectDay(LocalDate.parse("2026-11-03"))
        advanceUntilIdle()
        assertEquals(LocalDate.parse("2026-11-03"), viewModel.state.value.selectedDay)
        assertEquals(LocalDate.parse("2026-11-03"), started(handle).state.value.selectedDay)

        viewModel.selectDay(null)
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedDay)
    }

    @Test
    fun `chart bars carry the amount shown in their callout`() = runTest(dispatcher) {
        val state = started().state.value
        val months = checkNotNull(state.overview).lastTwelveMonths
        assertTrue(months.all { it.amount.startsWith("₱") })
        assertTrue(checkNotNull(state.days).weekdays.all { it.amount.startsWith("₱") })
        assertTrue(checkNotNull(state.trends).daily.all { it.amount.startsWith("₱") })
    }

    @Test
    fun `the selected tab survives in the saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        started(handle).selectTab(InsightsTab.Days)
        advanceUntilIdle()
        assertEquals(InsightsTab.Days, started(handle).state.value.tab)
    }

    @Test
    fun `no expenses at all shows the empty state`() = runTest(dispatcher) {
        reports.overviewOf = { sampleOverview(it.from, it.to).copy(count = 0, totalMinor = 0, perDayMinor = 0) }
        reports.reportOf = { sampleReport().copy(monthly = emptyList()) }
        assertTrue(started().state.value.empty)
    }

    @Test
    fun `lifestyle inflation is a live report entry with its headline`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(InflationSummary.NeedsIncome, viewModel.state.value.inflation)
        assertEquals(ReportKind.LifestyleInflation, viewModel.state.value.reports.first())
        assertEquals(listOf(TODAY), income.asOf.distinct())

        income.result.value = LifestyleInflation.NotEnoughData(YearMonth.parse("2026-10"), 12, 0, 2)
        advanceUntilIdle()
        assertEquals(InflationSummary.NotEnoughData, viewModel.state.value.inflation)

        income.result.value = LifestyleInflation.Ready(inflationReport(shareOfRaise = 0.42))
        advanceUntilIdle()
        assertEquals(
            InflationSummary.Ready(InflationTier.Moderate, InflationHeadline.ShareOfRaise("42%", "₱5,040", "₱12,000")),
            viewModel.state.value.inflation,
        )

        income.result.value =
            LifestyleInflation.Ready(
                inflationReport(shareOfRaise = null, raise = -500_000, spending = 0.97, income = 0.9),
            )
        advanceUntilIdle()
        assertEquals(
            InflationSummary.Ready(
                InflationTier.Moderate,
                InflationHeadline.IncomeDown("10%", SpendingChange(SpendingTrend.Down, "3%")),
            ),
            viewModel.state.value.inflation,
        )
    }

    @Test
    fun `projection and year-end is a live report entry with its headline numbers`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(ProjectionSummary.Empty, viewModel.state.value.projection)
        assertEquals(Route.Projection, routeOf(ReportKind.Projection))

        projection.data.value = projectionData()
        advanceUntilIdle()

        assertEquals(ProjectionSummary.Ready("₱29,481", "₱36,760", 2026, "₱365,000"), viewModel.state.value.projection)
    }

    @Test
    fun `compare tags is a live report entry naming the saved tags`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(CompareSummary.Empty, viewModel.state.value.compare)
        assertEquals(Route.CompareTags, routeOf(ReportKind.CompareTags))

        compare.saved.value = CompareSelection(listOf(COFFEE.id, SNACKS.id, EATING_OUT.id))
        advanceUntilIdle()

        assertEquals(CompareSummary.Ready(listOf("Coffee", "Snacks", "Eating Out")), viewModel.state.value.compare)
    }

    @Test
    fun `unusual spending is a live report entry counting this month's flagged expenses over all time`() =
        runTest(dispatcher) {
            val viewModel = started()
            assertEquals(UnusualSummary.NotEnoughData, viewModel.state.value.unusual)
            assertEquals(Route.UnusualSpending, routeOf(ReportKind.Unusual))
            assertEquals(listOf(DateRange()), unusual.ranges)

            unusual.reportOf = { SAMPLE_UNUSUAL }
            unusual.changes.value += 1
            advanceUntilIdle()

            assertEquals(UnusualSummary.ThisMonth(3), viewModel.state.value.unusual)
        }

    @Test
    fun `momentum is a live report entry summarizing all time with the saved settings`() = runTest(dispatcher) {
        val viewModel = started(onReports())
        assertEquals(MomentumSummary.NoSpending, viewModel.state.value.momentum)
        assertEquals(Route.Momentum(), routeOf(ReportKind.Momentum))
        assertEquals(MomentumCall(DateRange(), MomentumOptions()), momentum.calls.last())

        momentum.reportOf = { NO_BIG_MOMENTUM }
        momentum.changes.value += 1
        advanceUntilIdle()
        assertEquals(MomentumSummary.NoBigPurchases, viewModel.state.value.momentum)

        momentum.reportOf = { NOT_ENOUGH_MOMENTUM }
        momentum.changes.value += 1
        advanceUntilIdle()
        assertEquals(MomentumSummary.NeedsMore(4, 2), viewModel.state.value.momentum)

        momentum.reportOf = { SAMPLE_MOMENTUM }
        momentum.changes.value += 1
        advanceUntilIdle()
        assertEquals(MomentumSummary.Ready("1.3"), viewModel.state.value.momentum)

        tags.items.value = COMPARE_TAGS + RENT
        preferences.setMomentumSettings(MomentumSettings(500_000L, "PHP", listOf(RENT.id)))
        advanceUntilIdle()
        assertEquals(MomentumCall(DateRange(), MomentumOptions(500_000L, listOf(RENT.id))), momentum.calls.last())
    }

    @Test
    fun `momentum loads only once Reports opens and never holds up the rest of Insights`() = runTest(dispatcher) {
        momentum.silent = true
        val viewModel = started()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(MomentumSummary.Loading, viewModel.state.value.momentum)
        assertEquals(emptyList(), momentum.calls)

        viewModel.selectTab(InsightsTab.Reports)
        advanceUntilIdle()
        assertEquals(InsightsTab.Reports, viewModel.state.value.tab)
        assertEquals(MomentumSummary.Loading, viewModel.state.value.momentum)
        assertEquals(1, momentum.calls.size)

        viewModel.selectTab(InsightsTab.Overview)
        viewModel.selectTab(InsightsTab.Reports)
        advanceUntilIdle()
        assertEquals(1, momentum.calls.size)
    }

    private fun onReports() = SavedStateHandle(mapOf(InsightsConstants.TAB_STATE_KEY to InsightsTab.Reports))

    @Test
    fun `the momentum entry leaves out only tags that still exist`() = runTest(dispatcher) {
        preferences.setMomentumSettings(MomentumSettings(excludedTagIds = listOf(COFFEE.id, GONE_TAG_ID)))
        started(onReports())

        assertEquals(MomentumOptions(null, listOf(COFFEE.id)), momentum.calls.last().options)
    }

    @Test
    fun `momentum comes right before impulse and scenarios, the last two reports`() = runTest(dispatcher) {
        val reports = started().state.value.reports

        assertEquals(listOf(ReportKind.Impulse, ReportKind.Scenarios), reports.takeLast(2))
        assertEquals(ReportKind.Momentum, reports[reports.size - 3])
    }

    @Test
    fun `impulse is a live report entry summarizing all time with the saved settings`() = runTest(dispatcher) {
        val viewModel = started(onReports())
        assertEquals(ImpulseSummary.NoSpending, viewModel.state.value.impulse)
        assertEquals(Route.Impulse(), routeOf(ReportKind.Impulse))
        assertEquals(ImpulseCall(DateRange(), ImpulseOptions()), impulse.calls.last())

        impulse.reportOf = { SAMPLE_IMPULSE }
        impulse.changes.value += 1
        advanceUntilIdle()
        assertEquals(
            ImpulseSummary.Ready("41%", YearMonth.of(2026, 11), thisMonth = true),
            viewModel.state.value.impulse,
        )

        impulse.reportOf = { SAMPLE_IMPULSE.copy(current = SAMPLE_IMPULSE.previous) }
        impulse.changes.value += 1
        advanceUntilIdle()
        assertEquals(
            ImpulseSummary.Ready("39%", YearMonth.of(2026, 10), thisMonth = false),
            viewModel.state.value.impulse,
        )

        tags.items.value = COMPARE_TAGS
        preferences.setImpulseSettings(ImpulseSettings(15_000L, "PHP", listOf(COFFEE.id, GONE_TAG_ID)))
        advanceUntilIdle()
        assertEquals(ImpulseCall(DateRange(), ImpulseOptions(15_000L, listOf(COFFEE.id))), impulse.calls.last())

        impulse.failure.failing = true
        preferences.setImpulseSettings(ImpulseSettings(20_000L, "PHP", listOf(COFFEE.id)))
        advanceUntilIdle()
        assertIs<ImpulseSummary.Failed>(viewModel.state.value.impulse)
        impulse.failure.failing = false
        viewModel.retryReport(ReportKind.Impulse)
        advanceUntilIdle()
        assertIs<ImpulseSummary.Ready>(viewModel.state.value.impulse)
    }

    @Test
    fun `impulse loads only once Reports opens and never holds up the rest of Insights`() = runTest(dispatcher) {
        impulse.silent = true
        val viewModel = started()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(ImpulseSummary.Loading, viewModel.state.value.impulse)
        assertEquals(emptyList(), impulse.calls)

        viewModel.selectTab(InsightsTab.Reports)
        advanceUntilIdle()
        assertEquals(ImpulseSummary.Loading, viewModel.state.value.impulse)
        assertEquals(1, impulse.calls.size)

        viewModel.selectTab(InsightsTab.Overview)
        viewModel.selectTab(InsightsTab.Reports)
        advanceUntilIdle()
        assertEquals(1, impulse.calls.size)
    }

    @Test
    fun `scenarios is a live report entry with the yearly spending, loaded only once Reports opens`() =
        runTest(dispatcher) {
            val viewModel = started()
            assertEquals(ScenariosSummary.Loading, viewModel.state.value.scenarios)
            assertEquals(0, scenarios.reportCalls)
            assertEquals(Route.Scenarios(), routeOf(ReportKind.Scenarios))

            viewModel.selectTab(InsightsTab.Reports)
            advanceUntilIdle()
            assertEquals(ScenariosSummary.Ready("₱319,044"), viewModel.state.value.scenarios)
            viewModel.selectTab(InsightsTab.Overview)
            viewModel.selectTab(InsightsTab.Reports)
            advanceUntilIdle()
            assertEquals(1, scenarios.reportCalls)

            scenarios.reports.value = EMPTY_SCENARIOS.copy(historyCount = 4)
            advanceUntilIdle()
            assertEquals(ScenariosSummary.NoCompleteMonth, viewModel.state.value.scenarios)
            scenarios.reports.value = EMPTY_SCENARIOS
            advanceUntilIdle()
            assertEquals(ScenariosSummary.NoSpending, viewModel.state.value.scenarios)
        }

    @Test
    fun `a failed scenarios entry shows its error and retries on its own`() = runTest(dispatcher) {
        scenarios.failure.failing = true
        val viewModel = started(onReports())
        assertIs<ScenariosSummary.Failed>(viewModel.state.value.scenarios)
        scenarios.failure.failing = false
        viewModel.retryReport(ReportKind.Scenarios)
        advanceUntilIdle()
        assertIs<ScenariosSummary.Ready>(viewModel.state.value.scenarios)
    }

    @Test
    fun `unusual spending says nothing unusual when this month has no flags`() = runTest(dispatcher) {
        unusual.reportOf = { SAMPLE_UNUSUAL.copy(expenses = SAMPLE_UNUSUAL.expenses.drop(3)) }

        assertEquals(UnusualSummary.Quiet, started().state.value.unusual)
    }

    private fun inflationReport(
        shareOfRaise: Double?,
        raise: Long = 1_200_000,
        spending: Double = 1.504,
        income: Double = 1.3,
    ) = InflationReport(
        changeMonth = YearMonth.parse("2026-03"),
        beforeMonths = 2,
        afterMonths = 2,
        beforeAvgMinor = 1_000_000,
        afterAvgMinor = 1_504_000,
        incomeBeforeMinor = 4_000_000,
        incomeAfterMinor = 4_000_000 + raise,
        spendingMultiplier = spending,
        incomeMultiplier = income,
        inflationRatio = 0.7,
        tier = InflationTier.Moderate,
        extraSpendingPerMonthMinor = 504_000,
        raisePerMonthMinor = raise,
        shareOfRaise = shareOfRaise,
        months = emptyList(),
        changeIndex = 0,
    )

    private fun drill(kind: InsightDrillKind, key: String) = InsightDrill(kind, key, NOV_1, NOV_30)

    private fun drillTarget(kind: InsightDrillKind, key: String) = InsightTarget.Drill(drill(kind, key))
}
