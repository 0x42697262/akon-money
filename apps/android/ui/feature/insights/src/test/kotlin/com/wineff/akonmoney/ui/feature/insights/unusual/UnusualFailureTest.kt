package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FailureSwitch
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
import com.wineff.akonmoney.ui.feature.insights.FakeUnusualRepository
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

private val FAILURE_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private const val SCRUBBED_MONTH = 4

class UnusualFailureTest {
    private val dispatcher = StandardTestDispatcher()
    private val unusual = FakeUnusualRepository(reportOf = { SAMPLE_UNUSUAL })

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        repository: UnusualRepository = unusual,
        handle: SavedStateHandle = SavedStateHandle(),
    ): UnusualViewModel {
        val viewModel =
            UnusualViewModel(
                handle,
                repository,
                FakeTagRepository(UNUSUAL_TAGS),
                FakeCurrencyRepository(),
                FAILURE_CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a core error shows the error state and retry loads the report again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : UnusualRepository {
                override fun report(range: DateRange): Flow<UnusualSpending> = failure.guard(unusual.report(range))
            }
        val viewModel = started(guarded)
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(SAMPLE_EXPENSES.size, viewModel.state.value.flagged)
    }

    @Test
    fun `the scrubbed rate month, the tab and the custom range dialog survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle = handle)
        viewModel.selectRatePoint(SCRUBBED_MONTH)
        viewModel.selectTab(UnusualTab.Spikes)
        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()

        val restored = started(handle = handle.afterProcessDeath()).state.value

        assertEquals(SCRUBBED_MONTH, restored.ratePoint)
        assertEquals(UnusualTab.Spikes, restored.tab)
        assertEquals(UnusualDialog.CustomRange, restored.dialog)
    }
}
