package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.feature.insights.EMPTY_PROJECTION
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeProjectionRepository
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
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-13T20:30:00Z"), ZoneId.of("Asia/Manila"))

class ProjectionViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        repository: FakeProjectionRepository,
        handle: SavedStateHandle = SavedStateHandle(),
    ): ProjectionViewModel {
        val viewModel = ProjectionViewModel(handle, repository, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the next-month card shows the range, the central estimate and the change vs the 3-month average`() =
        runTest(dispatcher) {
            val state = started(FakeProjectionRepository(projectionData())).state.value

            assertFalse(state.loading)
            assertFalse(state.empty)
            assertEquals(ProjectionMethod.Weighted, state.method)
            assertEquals(
                NextMonthUi(DEC_2026, low = "₱29,481", high = "₱36,760", central = "₱33,120", direction = "+6%"),
                assertNotNull(state.projection).next,
            )
        }

    @Test
    fun `the fan chart keeps the last 12 actual months and joins the band at the last actual month`() =
        runTest(dispatcher) {
            val fan = assertNotNull(started(FakeProjectionRepository(projectionData())).state.value.projection).fan

            val months = (2L until 14L).map { OCT_2025.plusMonths(it) } + FORECAST.map { it.month }
            assertEquals(months, fan.months)
            assertEquals(MONTH_TOTALS.takeLast(12) + listOf(null, null, null), fan.actual)
            val joined = List(11) { null } + listOf(MONTH_TOTALS.last())
            assertEquals(joined + FORECAST.map { it.central }, fan.projection)
            assertEquals(joined + FORECAST.map { it.low }, fan.low)
            assertEquals(joined + FORECAST.map { it.high }, fan.high)
            assertEquals("₱33,120", fan.nextCentral)
        }

    @Test
    fun `per-category projections keep the top 10 with sparkline fractions and the new peak badge`() =
        runTest(dispatcher) {
            val rows = assertNotNull(
                started(FakeProjectionRepository(projectionData())).state.value.projection,
            ).categories

            assertEquals(10, rows.size)
            assertEquals(CATEGORIES.take(10).map { it.category }, rows.map { it.name })
            assertEquals(listOf(false, false, true) + List(7) { false }, rows.map { it.newPeak })
            assertEquals("₱11,000", rows[0].projected)
            assertEquals("₱11,250", rows[2].projected)
            assertEquals(CATEGORIES[0].recent.map { (it / CATEGORIES[0].recentMax).toFloat() }, rows[0].recent)
        }

    @Test
    fun `switching the method saves it through the repository`() = runTest(dispatcher) {
        val repository = FakeProjectionRepository(projectionData())
        val viewModel = started(repository)

        viewModel.setMethod(ProjectionMethod.Linear)
        advanceUntilIdle()

        assertEquals(listOf(ProjectionMethod.Linear), repository.methods)
        assertEquals(ProjectionMethod.Linear, viewModel.state.value.method)
    }

    @Test
    fun `record current replaces the same month and method and keeps the rest`() = runTest(dispatcher) {
        val oldWeighted =
            StoredProjection("2026-12", ProjectionMethod.Weighted, 30_000.0, 27_000.0, 33_000.0, "2026-11-01")
        val linear = StoredProjection("2026-12", ProjectionMethod.Linear, 31_000.0, 28_000.0, 34_000.0, "2026-11-02")
        val october = StoredProjection("2026-10", ProjectionMethod.Weighted, 33_000.0, 30_000.0, 36_000.0, "2026-09-30")
        val repository = FakeProjectionRepository(projectionData(recorded = listOf(october, oldWeighted, linear)))
        val viewModel = started(repository)

        viewModel.recordCurrent()
        advanceUntilIdle()

        val recorded =
            StoredProjection("2026-12", ProjectionMethod.Weighted, 33_120.0, 29_480.5, 36_759.5, "2026-11-14")
        assertEquals(listOf(october, linear, recorded), repository.saved.single())
        assertEquals(3, assertNotNull(viewModel.state.value.projection).recordedCount)
    }

    @Test
    fun `accuracy compares recorded projections with completed actual months only`() = runTest(dispatcher) {
        val october = StoredProjection("2026-10", ProjectionMethod.Weighted, 33_000.0, 30_000.0, 36_000.0, "2026-09-30")
        val november = StoredProjection("2026-11", ProjectionMethod.Linear, 30_000.0, 27_000.0, 33_000.0, "2026-10-31")
        val repository = FakeProjectionRepository(projectionData(recorded = listOf(october, november)))

        val projection = assertNotNull(started(repository).state.value.projection)

        assertEquals(listOf(AccuracyBarUi(OCT_2026, projected = 33_000.0, actual = 35_250.0)), projection.accuracy)
        assertEquals(2, projection.recordedCount)
    }

    @Test
    fun `nothing is recorded without a next-month projection`() = runTest(dispatcher) {
        val repository = FakeProjectionRepository(EMPTY_PROJECTION)
        val viewModel = started(repository)

        viewModel.recordCurrent()
        advanceUntilIdle()

        assertTrue(repository.saved.isEmpty())
    }

    @Test
    fun `the year-end tab maps the forecast, pace, categories and remaining months`() = runTest(dispatcher) {
        val year = assertNotNull(started(FakeProjectionRepository(projectionData())).state.value.yearEnd)

        assertEquals(2026, year.year)
        assertEquals("₱365,000", year.projectedAnnual)
        assertEquals("₱318,000", year.ytd)
        assertEquals("87%", year.spentPercent)
        assertEquals(318 to 365, year.asOfDay to year.daysInYear)
        assertEquals(TrafficLight.Red, year.traffic)
        assertEquals("₱300,000", year.priorYear)
        assertEquals(PACE.map { it.day }, year.pace.days)
        assertEquals(PACE.map { it.current }, year.pace.current)
        assertEquals(PACE.map { it.prior }, year.pace.prior)
        assertEquals(PACE.map { it.projection }, year.pace.projection)
        assertEquals(8, year.categories.size)
        assertEquals(YEAR_CATEGORIES.take(8).map { it.category }, year.categories.map { it.name })
        assertEquals("₱105,300", year.categories[0].projected)
        assertEquals("₱81,000", year.categories[0].prior)
        assertEquals(1f, year.categories[0].projectedFraction)
        assertEquals(
            (YEAR_CATEGORIES[0].priorAnnual / YEAR_CATEGORIES[0].projectedAnnual).toFloat(),
            year.categories[0].priorFraction,
        )
        assertEquals(REMAINING.map { RemainingUi(it.month, it.actual, it.projected) }, year.remaining)
    }

    @Test
    fun `green and amber traffic map too and no prior year hides the comparison`() = runTest(dispatcher) {
        val repository = FakeProjectionRepository(projectionData().copy(yearEnd = yearEnd(TrafficLight.Green)))
        val viewModel = started(repository)
        assertEquals(TrafficLight.Green, viewModel.state.value.yearEnd?.traffic)

        repository.data.value = projectionData().copy(yearEnd = yearEnd(TrafficLight.Amber, prior = 0.0))
        advanceUntilIdle()
        assertEquals(TrafficLight.Amber, viewModel.state.value.yearEnd?.traffic)
        assertNull(viewModel.state.value.yearEnd?.priorYear)
    }

    @Test
    fun `no spending is the empty state`() = runTest(dispatcher) {
        val state = started(FakeProjectionRepository(EMPTY_PROJECTION)).state.value

        assertFalse(state.loading)
        assertTrue(state.empty)
        assertNull(state.projection)
        assertNull(state.yearEnd)
    }

    @Test
    fun `the tab survives in the saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(FakeProjectionRepository(projectionData()), handle)

        viewModel.selectTab(ProjectionTab.YearEnd)
        advanceUntilIdle()
        assertEquals(ProjectionTab.YearEnd, viewModel.state.value.tab)

        assertEquals(ProjectionTab.YearEnd, started(FakeProjectionRepository(projectionData()), handle).state.value.tab)
    }

    @Test
    fun `the reports entry summary reads the next-month range and the year-end pace`() {
        val format = CurrencyFormat("₱", 2)
        assertEquals(
            ProjectionSummary.Ready("₱29,481", "₱36,760", 2026, "₱365,000"),
            projectionSummary(projectionData(), format),
        )
        assertEquals(
            ProjectionSummary.Ready("₱29,481", "₱36,760", null, null),
            projectionSummary(projectionData().copy(yearEnd = null), format),
        )
        assertEquals(ProjectionSummary.Empty, projectionSummary(EMPTY_PROJECTION, format))
    }
}
