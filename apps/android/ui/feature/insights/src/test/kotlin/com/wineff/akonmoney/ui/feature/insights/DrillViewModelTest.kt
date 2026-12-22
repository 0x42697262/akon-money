package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.tierSeed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val NOV_1: LocalDate = LocalDate.parse("2026-11-01")
private val NOV_30: LocalDate = LocalDate.parse("2026-11-30")
private val TODAY: LocalDate = LocalDate.parse("2026-11-14")
private val OCT_1: LocalDate = LocalDate.parse("2026-10-01")
private val OCT_31: LocalDate = LocalDate.parse("2026-10-31")
private val SEP_1: LocalDate = LocalDate.parse("2026-09-01")
private val MANILA: ZoneId = ZoneId.of("Asia/Manila")

class DrillViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val reports = FakeReportRepository(drillOf = { sampleDrill(it.from, minOf(it.to, TODAY)) })

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeCurrencyRepository()
        val currency =
            object : CurrencyRepository by fake {
                override fun mainCurrency(): Flow<Currency> = failure.guard(fake.mainCurrency())
            }
        val viewModel =
            DrillViewModel(SavedStateHandle(), food(), reports, FakeTagRepository(), currency, MANILA, TODAY)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun TestScope.started(drill: InsightDrill, handle: SavedStateHandle = SavedStateHandle()): DrillViewModel {
        val viewModel =
            DrillViewModel(handle, drill, reports, FakeTagRepository(), FakeCurrencyRepository(), MANILA, TODAY)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun food() = InsightDrill(InsightDrillKind.Category, "Food", NOV_1, NOV_30)

    @Test
    fun `a category drill shows its total, change, share line, bars and expenses by day`() = runTest(dispatcher) {
        val state = started(food()).state.value

        assertEquals(DrillCall(DrillFilter.Group(GroupBy.Category, "Food"), NOV_1, NOV_30), reports.drills.single())
        assertEquals(LoadState.Content, state.load)
        assertEquals("₱7,210", state.total)
        assertEquals(ChangeLabel.Percent("+32%", Trend.Up), state.change)
        assertEquals(Triple(39, 3L, "₱328"), Triple(state.share, state.count, state.average))
        assertEquals(12, state.months.size)
        assertEquals(listOf("2026-11"), state.months.filter { it.highlighted }.map { it.key })
        assertEquals(listOf("Daily Food", "Grocery"), state.tags.map { it.name })
        assertEquals(listOf(TODAY, LocalDate.parse("2026-11-13")), state.days.map { it.date })
        assertEquals("₱1,223.75", state.days[1].total)
        val lunch = state.days.first().rows.single()
        assertEquals(
            Triple("Jollibee lunch", LocalTime.of(12, 20), "₱189"),
            Triple(lunch.note, lunch.time, lunch.amount),
        )
    }

    @Test
    fun `a tag chip narrows the expenses and tapping it again clears it`() = runTest(dispatcher) {
        val viewModel = started(food())
        viewModel.selectTag(GROCERY_TAG.id)
        advanceUntilIdle()
        assertEquals(listOf(2L), viewModel.state.value.days.flatMap { day -> day.rows.map { it.id } })

        viewModel.selectTag(GROCERY_TAG.id)
        advanceUntilIdle()
        assertNull(viewModel.state.value.selectedTag)
        assertEquals(3, viewModel.state.value.days.sumOf { it.rows.size })
    }

    @Test
    fun `selecting a month bar switches the header and list to that month in place`() = runTest(dispatcher) {
        reports.drillOf = { call ->
            if (call.from == OCT_1) {
                sampleDrill(call.from, call.to).copy(
                    totalMinor = 1_174_200,
                    count = 36,
                    expenses = listOf(sampleExpense(9, "2026-10-31", 41_200, "Samgyup with team", FOOD_TAG)),
                )
            } else {
                sampleDrill(call.from, minOf(call.to, TODAY))
            }
        }
        val handle = SavedStateHandle()
        val viewModel = started(food(), handle)
        viewModel.selectMonths(BarSelection(included = setOf("2026-10")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(DrillCall(DrillFilter.Group(GroupBy.Category, "Food"), OCT_1, OCT_31), reports.drills.last())
        assertEquals(listOf(YearMonth.of(2026, 10)), state.selectedMonths)
        assertEquals("₱11,742" to 36L, state.total to state.count)
        assertEquals(OCT_1 to OCT_31, state.from to state.to)
        assertEquals(listOf(9L), state.days.flatMap { day -> day.rows.map { it.id } })
        assertEquals("2026-11", state.months.last().key)
        assertEquals(
            HistorySeed(tagIds = listOf(FOOD_TAG.id, GROCERY_TAG.id), from = OCT_1, to = OCT_31),
            state.history,
        )
        assertEquals(listOf(YearMonth.of(2026, 10)), started(food(), handle).state.value.selectedMonths)

        viewModel.selectMonths(BarSelection())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.selectedMonths.isEmpty())
        assertEquals("₱7,210" to NOV_1, viewModel.state.value.total to viewModel.state.value.from)
    }

    @Test
    fun `a month drill selects other months under the same month filter`() = runTest(dispatcher) {
        val viewModel = started(InsightDrill(InsightDrillKind.Month, "2026-11", NOV_1, NOV_30))
        viewModel.selectMonths(BarSelection(included = setOf("2026-10")))
        advanceUntilIdle()
        assertEquals(DrillCall(DrillFilter.Month(YearMonth.of(2026, 10)), OCT_1, OCT_31), reports.drills.last())
    }

    @Test
    fun `two month bars add up the header and list both months`() = runTest(dispatcher) {
        reports.drillOf = { call ->
            when (call.from) {
                OCT_1 ->
                    sampleDrill(call.from, call.to).copy(
                        totalMinor = 1_174_200,
                        count = 36,
                        sharePct = 40.0,
                        expenses = listOf(sampleExpense(9, "2026-10-31", 41_200, "Samgyup with team", FOOD_TAG)),
                    )

                SEP_1 ->
                    sampleDrill(call.from, call.to).copy(
                        totalMinor = 500_000,
                        count = 14,
                        sharePct = 25.0,
                        expenses = listOf(sampleExpense(8, "2026-09-02", 12_000, "Groceries", GROCERY_TAG)),
                    )

                else -> sampleDrill(call.from, minOf(call.to, TODAY))
            }
        }
        val viewModel = started(food())
        viewModel.selectMonths(BarSelection(included = setOf("2026-09", "2026-10")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(YearMonth.of(2026, 9), YearMonth.of(2026, 10)), state.selectedMonths)
        assertEquals("₱16,742" to 50L, state.total to state.count)
        assertEquals(SEP_1 to OCT_31, state.from to state.to)
        assertEquals(listOf(9L, 8L), state.days.flatMap { day -> day.rows.map { it.id } })
        assertEquals(ChangeLabel.None, state.change)
        assertEquals(34, state.share)
    }

    @Test
    fun `an excluded month bar leaves the other months in the header and list`() = runTest(dispatcher) {
        val viewModel = started(food())
        viewModel.selectMonths(BarSelection(excluded = setOf("2026-11")))
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(11, state.selectedMonths.size)
        assertEquals(YearMonth.of(2025, 12), state.selectedMonths.first())
        assertEquals("₱79,310", state.total)
    }

    @Test
    fun `the history icon filters History to the category's tags`() = runTest(dispatcher) {
        assertEquals(
            HistorySeed(tagIds = listOf(FOOD_TAG.id, GROCERY_TAG.id), from = NOV_1, to = TODAY),
            started(food()).state.value.history,
        )
    }

    @Test
    fun `weekday, month and tier drills send their own filter and history seed`() = runTest(dispatcher) {
        val saturday = started(InsightDrill(InsightDrillKind.Weekday, "6", NOV_1, NOV_30)).state.value
        assertEquals(DrillFilter.Weekday(DayOfWeek.SATURDAY), reports.drills.last().filter)
        assertEquals(HistorySeed(from = NOV_1, to = TODAY, weekdays = listOf(6)), saturday.history)

        val october =
            InsightDrill(
                InsightDrillKind.Month,
                "2026-10",
                LocalDate.parse("2026-10-01"),
                LocalDate.parse("2026-10-31"),
            )
        started(october)
        assertEquals(DrillFilter.Month(YearMonth.of(2026, 10)), reports.drills.last().filter)

        val medium = started(InsightDrill(InsightDrillKind.Tier, "Medium", NOV_1, NOV_30)).state.value
        assertEquals(DrillFilter.Tier("Medium"), reports.drills.last().filter)
        assertEquals(
            HistorySeed(from = NOV_1, to = TODAY, minAmountMinor = 10_001, maxAmountMinor = 50_000),
            medium.history,
        )
    }

    @Test
    fun `tier bounds come from the store's tiers`() {
        assertEquals(null to 2_000L, tierSeed("Micro", CENTAVO_TIERS))
        assertEquals(500_001L to null, tierSeed("Massive", CENTAVO_TIERS))
        assertEquals(21L to 100L, tierSeed("Small", listOf(SpendingTier("Small", 21, 100))))
        assertNull(tierSeed("Huge", CENTAVO_TIERS))
    }

    @Test
    fun `tier drills ask the store for tiers in the main currency's exponent`() = runTest(dispatcher) {
        started(InsightDrill(InsightDrillKind.Tier, "Medium", NOV_1, NOV_30))
        assertEquals(listOf(PHP.exponent), reports.tierExponents.distinct())
    }

    @Test
    fun `uncategorized has no history filter`() = runTest(dispatcher) {
        val state = started(InsightDrill(InsightDrillKind.Category, "Uncategorized", NOV_1, NOV_30)).state.value
        assertNull(state.history)
    }
}
