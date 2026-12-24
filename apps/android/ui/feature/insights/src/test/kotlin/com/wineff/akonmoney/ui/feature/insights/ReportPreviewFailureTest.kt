package com.wineff.akonmoney.ui.feature.insights

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.compare.COMPARE_TAGS
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.EMPTY_IMPULSE
import com.wineff.akonmoney.ui.feature.insights.momentum.EMPTY_MOMENTUM
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.scenarios.FakeScenariosRepository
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
import java.time.Instant
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private val PREVIEW_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))

class ReportPreviewFailureTest {
    private val dispatcher = StandardTestDispatcher()
    private val failure = FailureSwitch()
    private val projection = FakeProjectionRepository()
    private val unusual = FakeUnusualRepository()
    private val compare = FakeCompareRepository()
    private val momentum = FakeMomentumRepository(reportOf = { EMPTY_MOMENTUM })
    private lateinit var previews: FakeReportPreviewRepository

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val failingProjection =
        object : ProjectionRepository by projection {
            override fun projection(): Flow<ProjectionData> = failure.guard(projection.projection())
        }
    private val failingUnusual =
        object : UnusualRepository by unusual {
            override fun report(range: DateRange): Flow<UnusualSpending> = failure.guard(unusual.report(range))
        }
    private val failingCompare =
        object : CompareRepository by compare {
            override fun selection(): Flow<CompareSelection> = failure.guard(compare.selection())
        }

    private fun TestScope.started(
        projectionSource: ProjectionRepository = projection,
        unusualSource: UnusualRepository = unusual,
        compareSource: CompareRepository = compare,
    ): InsightsViewModel {
        previews = FakeReportPreviewRepository(projectionSource, unusualSource)
        val sources =
            ReportSources(
                FakeIncomeRepository(),
                previews,
                compareSource,
                FakeTagRepository(COMPARE_TAGS),
                momentum,
                FakeImpulseRepository(reportOf = { EMPTY_IMPULSE }),
                FakeScenariosRepository(),
            )
        val viewModel =
            InsightsViewModel(
                SavedStateHandle(),
                FakeReportRepository(),
                FakePreferencesRepository(),
                sources,
                FakeCurrencyRepository(),
                PREVIEW_CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a failing projection preview leaves the rest of Insights working`() = runTest(dispatcher) {
        val state = started(projectionSource = failingProjection).state.value

        assertEquals(LoadState.Content, state.load)
        assertNotNull(state.overview)
        assertEquals(ProjectionSummary.Failed(ErrorCode.StorageFailed), state.projection)
        assertEquals(CompareSummary.Empty, state.compare)
    }

    @Test
    fun `a failing unusual spending preview leaves the rest of Insights working`() = runTest(dispatcher) {
        val state = started(unusualSource = failingUnusual).state.value

        assertEquals(LoadState.Content, state.load)
        assertNotNull(state.overview)
        assertEquals(UnusualSummary.Failed(ErrorCode.StorageFailed), state.unusual)
        assertEquals(CompareSummary.Empty, state.compare)
    }

    @Test
    fun `a failing compare tags preview leaves the rest of Insights working`() = runTest(dispatcher) {
        val state = started(compareSource = failingCompare).state.value

        assertEquals(LoadState.Content, state.load)
        assertNotNull(state.overview)
        assertEquals(CompareSummary.Failed(ErrorCode.StorageFailed), state.compare)
        assertEquals(ProjectionSummary.Empty, state.projection)
        assertEquals(UnusualSummary.NotEnoughData, state.unusual)
    }

    @Test
    fun `a failing momentum preview leaves the rest of Insights working and retries on its own`() =
        runTest(dispatcher) {
            momentum.failure.failing = true
            val viewModel = started()
            viewModel.selectTab(InsightsTab.Reports)
            advanceUntilIdle()
            val failed = viewModel.state.value

            assertEquals(LoadState.Content, failed.load)
            assertNotNull(failed.overview)
            assertEquals(MomentumSummary.Failed(ErrorCode.StorageFailed), failed.momentum)
            assertEquals(UnusualSummary.NotEnoughData, failed.unusual)
            assertEquals(CompareSummary.Empty, failed.compare)
            val previewLoads = previews.collections

            momentum.failure.failing = false
            viewModel.retryReport(ReportKind.Momentum)
            advanceUntilIdle()

            assertEquals(MomentumSummary.NoSpending, viewModel.state.value.momentum)
            assertEquals(previewLoads, previews.collections)
        }

    @Test
    fun `retrying the projection preview loads it again`() = runTest(dispatcher) {
        val viewModel = started(projectionSource = failingProjection)
        assertEquals(ProjectionSummary.Failed(ErrorCode.StorageFailed), viewModel.state.value.projection)
        assertEquals(LoadState.Content, viewModel.state.value.load)

        failure.failing = false
        viewModel.retryReport(ReportKind.Projection)
        advanceUntilIdle()

        assertEquals(ProjectionSummary.Empty, viewModel.state.value.projection)
        assertEquals(UnusualSummary.NotEnoughData, viewModel.state.value.unusual)
    }

    @Test
    fun `retrying the unusual spending preview loads it again`() = runTest(dispatcher) {
        val viewModel = started(unusualSource = failingUnusual)
        assertEquals(UnusualSummary.Failed(ErrorCode.StorageFailed), viewModel.state.value.unusual)
        assertEquals(LoadState.Content, viewModel.state.value.load)

        failure.failing = false
        viewModel.retryReport(ReportKind.Unusual)
        advanceUntilIdle()

        assertEquals(UnusualSummary.NotEnoughData, viewModel.state.value.unusual)
    }

    @Test
    fun `retrying the compare tags preview loads it again`() = runTest(dispatcher) {
        val viewModel = started(compareSource = failingCompare)
        assertEquals(CompareSummary.Failed(ErrorCode.StorageFailed), viewModel.state.value.compare)
        assertEquals(LoadState.Content, viewModel.state.value.load)

        failure.failing = false
        viewModel.retryReport(ReportKind.CompareTags)
        advanceUntilIdle()

        assertEquals(CompareSummary.Empty, viewModel.state.value.compare)
    }

    @Test
    fun `the projection and unusual previews share one report load per change`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(1, previews.collections)

        unusual.reportOf = { SAMPLE_UNUSUAL }
        unusual.changes.value += 1
        advanceUntilIdle()

        assertEquals(UnusualSummary.ThisMonth(3), viewModel.state.value.unusual)
        assertEquals(1, previews.collections)
    }
}
