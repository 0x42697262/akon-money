package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FailureSwitch
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeProjectionRepository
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
import kotlin.test.assertTrue

private val FAILURE_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-13T20:30:00Z"), ZoneId.of("Asia/Manila"))
private const val SYNTHETIC_WRITE_FAILURE = "synthetic projection write failure"
private const val SYNTHETIC_MALFORMED = "synthetic malformed projections"

class ProjectionFailureTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        repository: ProjectionRepository,
        handle: SavedStateHandle = SavedStateHandle(),
    ): ProjectionViewModel {
        val viewModel = ProjectionViewModel(handle, repository, FakeCurrencyRepository(), FAILURE_CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a core error shows the error state and retry loads the projection again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeProjectionRepository(projectionData())
        val guarded =
            object : ProjectionRepository by fake {
                override fun projection(): Flow<ProjectionData> = failure.guard(fake.projection())
            }
        val viewModel = started(guarded)
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertNotNull(viewModel.state.value.projection)
    }

    @Test
    fun `a refused method write reports its error code`() = runTest(dispatcher) {
        val fake = FakeProjectionRepository(projectionData())
        val refusing =
            object : ProjectionRepository by fake {
                override suspend fun setMethod(method: ProjectionMethod): Unit =
                    throw DomainError.Storage(SYNTHETIC_WRITE_FAILURE)
            }
        val viewModel = started(refusing)

        viewModel.events.test {
            viewModel.setMethod(ProjectionMethod.Linear)
            advanceUntilIdle()
            assertEquals(ProjectionEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(ProjectionMethod.Weighted, viewModel.state.value.method)
    }

    @Test
    fun `an unreadable saved projection list reports its error code instead of crashing`() = runTest(dispatcher) {
        val fake = FakeProjectionRepository(projectionData())
        val refusing =
            object : ProjectionRepository by fake {
                override suspend fun record(entry: StoredProjection): Unit =
                    throw DomainError.StoredValueMalformed(SYNTHETIC_MALFORMED)
            }
        val viewModel = started(refusing)

        viewModel.events.test {
            viewModel.recordCurrent()
            advanceUntilIdle()
            assertEquals(ProjectionEvent.SaveFailed(ErrorCode.StoredValueMalformed), awaitItem())
        }
        assertTrue(fake.saved.isEmpty())
    }

    @Test
    fun `the tab survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        started(FakeProjectionRepository(projectionData()), handle).selectTab(ProjectionTab.YearEnd)
        advanceUntilIdle()

        val restored = started(FakeProjectionRepository(projectionData()), handle.afterProcessDeath())

        assertEquals(ProjectionTab.YearEnd, restored.state.value.tab)
    }
}
