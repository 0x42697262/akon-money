package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualRate
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
import com.wineff.akonmoney.ui.feature.insights.FakeUnusualRepository
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.GIFTS
import com.wineff.akonmoney.ui.feature.insights.compare.INTERNET
import kotlinx.coroutines.Dispatchers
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
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))

class UnusualViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val unusual = FakeUnusualRepository(reportOf = { SAMPLE_UNUSUAL })
    private val tags = FakeTagRepository(UNUSUAL_TAGS)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): UnusualViewModel {
        val viewModel = UnusualViewModel(handle, unusual, tags, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the default period is all time like the old app and rows map with tag, wording and a day seed`() =
        runTest(dispatcher) {
            val state = started().state.value

            assertEquals(LoadState.Content, state.load)
            assertFalse(state.empty)
            assertEquals(InsightsPeriod(InsightsRange.All), state.period)
            assertEquals(listOf(DateRange()), unusual.ranges)
            assertEquals(SAMPLE_EXPENSES.size, state.flagged)
            val first = state.expenses.first()
            assertEquals(EATING_OUT, first.tag)
            assertEquals("₱2,520", first.amount)
            assertEquals("Anniversary dinner at the rooftop place downtown", first.note)
            assertEquals(UnusualSeverity.Extreme, first.severity)
            assertEquals("4.2", first.multiple)
            assertEquals("₱600", first.median)
            val day = LocalDate.parse("2026-11-12")
            assertEquals(HistorySeed(from = day, to = day), first.history)
            assertEquals("6.9", state.expenses[1].multiple)
            assertEquals("₱12,345,678.90", state.expenses[3].amount)
        }

    @Test
    fun `an expense with no tag left or no median keeps its engine name and the larger-than-usual wording`() =
        runTest(dispatcher) {
            val row = started().state.value.expenses.single { it.id == 106L }

            assertEquals(Tag(UnusualConstants.FALLBACK_TAG_ID, "Uncategorized", "#8E8E93", "", false), row.tag)
            assertNull(row.multiple)
        }

    @Test
    fun `severity and spike kinds read as the old app's badges`() {
        assertEquals(R.string.unusual_badge_notable, severityLabel(UnusualSeverity.Notable))
        assertEquals(R.string.unusual_badge_unusual, severityLabel(UnusualSeverity.Unusual))
        assertEquals(R.string.unusual_badge_extreme, severityLabel(UnusualSeverity.Extreme))
        assertEquals(R.string.unusual_kind_spike, spikeLabel(SpikeKind.Spike))
        assertEquals(R.string.unusual_kind_fresh_return, spikeLabel(SpikeKind.FreshReturn))
        assertEquals(R.string.unusual_kind_fresh_spike, spikeLabel(SpikeKind.FreshSpike))
    }

    @Test
    fun `spikes carry the median ratio, the quiet gap and whether they are also historically unusual`() =
        runTest(dispatcher) {
            val state = started().state.value

            assertEquals(SAMPLE_SPIKES.size, state.spikeCount)
            val (spike, fresh, back, plain) = state.spikes
            assertEquals(SpikeKind.Spike, spike.kind)
            assertEquals("4.1", spike.ratio)
            assertEquals("₱620", spike.baseline)
            assertNull(spike.gapDays)
            assertTrue(spike.rare)
            assertEquals(GIFTS, fresh.tag)
            assertEquals("5.1", fresh.ratio)
            assertEquals(72L, fresh.gapDays)
            assertFalse(fresh.rare)
            assertEquals(INTERNET, back.tag)
            assertNull(back.ratio)
            assertEquals(45L, back.gapDays)
            assertEquals("Fiber plan back on", back.note)
            val day = LocalDate.parse("2026-10-02")
            assertEquals(HistorySeed(from = day, to = day), plain.history)
        }

    @Test
    fun `the rate chart, heatmap and comeback lanes line up with the engine months and dates`() = runTest(dispatcher) {
        val state = started().state.value

        val rates = assertNotNull(state.rates)
        assertEquals(SAMPLE_MONTHS, rates.months)
        assertEquals(listOf("2%", "3.5%", "4.1%", "2.8%", "6.3%", "7.5%"), rates.rateTexts)
        assertEquals("5%", rates.baselineText)
        assertEquals("7.5%", rates.latest)
        val heatmap = assertNotNull(state.heatmap)
        assertEquals(SAMPLE_MONTHS, heatmap.months)
        assertEquals(EATING_OUT, heatmap.rows.first().tag)
        assertEquals(listOf(0, 1, 0, 2, 1, 1), heatmap.rows.first().counts)
        val returns = assertNotNull(state.returns)
        assertEquals(LocalDate.parse("2026-01-02"), returns.first)
        assertEquals(LocalDate.parse("2026-11-14"), returns.last)
        val gifts = returns.lanes.first()
        assertEquals(GIFTS, gifts.tag)
        assertEquals(2, gifts.returns)
        assertEquals(LocalDate.parse("2026-11-05"), gifts.lastReturn)
        assertEquals(72L, gifts.lastGap)
        assertTrue(gifts.marks.all { it in 0f..1f })
        assertEquals(gifts.spans.last().start, gifts.marks.last())
    }

    @Test
    fun `changing the period re-runs the report over the picked range`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setRange(InsightsRange.ThreeMonths)
        advanceUntilIdle()

        assertEquals(InsightsPeriod(InsightsRange.ThreeMonths), viewModel.state.value.period)
        assertEquals(DateRange(LocalDate.parse("2026-09-01"), UNUSUAL_TODAY), unusual.ranges.last())

        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(UnusualDialog.CustomRange, viewModel.state.value.dialog)
        assertEquals(InsightsRange.ThreeMonths, viewModel.state.value.period.range)

        val from = LocalDate.parse("2026-05-01")
        val to = LocalDate.parse("2026-06-30")
        viewModel.setCustomRange(to, from)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertNull(state.dialog)
        assertEquals(InsightsPeriod(InsightsRange.Custom, from, to), state.period)
        assertEquals(DateRange(from, to), unusual.ranges.last())
        assertEquals(from, state.from)
        assertEquals(to, state.to)
    }

    @Test
    fun `the period and tab survive in saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle)
        viewModel.selectTab(UnusualTab.Spikes)
        viewModel.setRange(InsightsRange.LastMonth)
        advanceUntilIdle()

        val restored = started(handle).state.value

        assertEquals(UnusualTab.Spikes, restored.tab)
        assertEquals(InsightsPeriod(InsightsRange.LastMonth), restored.period)
        assertEquals(DateRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31")), unusual.ranges.last())
    }

    @Test
    fun `no spending in the range is the empty state`() = runTest(dispatcher) {
        unusual.reportOf = { UnusualSpending.EMPTY }

        val state = started().state.value

        assertTrue(state.empty)
        assertEquals(emptyList(), state.expenses)
        assertEquals(emptyList(), state.spikes)
        assertNull(state.rates)
        assertNull(state.heatmap)
        assertNull(state.returns)
    }

    @Test
    fun `too little history shows empty cards instead of a chart`() = runTest(dispatcher) {
        unusual.reportOf = {
            UnusualSpending.EMPTY.copy(
                transactionCount = 5,
                rates = listOf(UnusualRate(YearMonth.parse("2026-11"), 0, 5, 0.0)),
                heatMonths = listOf(YearMonth.parse("2026-11")),
                first = UNUSUAL_TODAY,
                last = UNUSUAL_TODAY,
            )
        }

        val state = started().state.value

        assertFalse(state.empty)
        assertEquals(emptyList(), state.expenses)
        assertNull(state.rates)
        assertNull(state.heatmap)
        assertEquals(emptyList(), assertNotNull(state.returns).lanes)
    }

    @Test
    fun `the reports entry counts this month's flagged expenses`() {
        assertEquals(UnusualSummary.ThisMonth(3), unusualSummary(SAMPLE_UNUSUAL, UNUSUAL_TODAY))
        assertEquals(UnusualSummary.Quiet, unusualSummary(SAMPLE_UNUSUAL, LocalDate.parse("2026-12-01")))
        assertEquals(UnusualSummary.NotEnoughData, unusualSummary(UnusualSpending.EMPTY, UNUSUAL_TODAY))
    }
}
