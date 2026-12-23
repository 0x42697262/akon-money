package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.insights.FailureSwitch
import com.wineff.akonmoney.ui.feature.insights.FakeCompareRepository
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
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
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val FAILURE_CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-14T04:00:00Z"), ZoneId.of("Asia/Manila"))
private const val SYNTHETIC_WRITE_FAILURE = "synthetic compare write failure"
private const val SCRUBBED_MONTH = 3

class CompareFailureTest {
    private val dispatcher = StandardTestDispatcher()
    private val compare =
        FakeCompareRepository(
            initial = CompareSelection(listOf(COFFEE.id, SNACKS.id)),
            comparisonOf = { sampleComparison(it.tagIds) },
        )

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        repository: CompareRepository = compare,
        handle: SavedStateHandle = SavedStateHandle(),
    ): CompareViewModel {
        val viewModel =
            CompareViewModel(
                handle,
                repository,
                FakeTagRepository(COMPARE_TAGS),
                FakePreferencesRepository(),
                FakeCurrencyRepository(),
                FAILURE_CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun refusing(): CompareRepository = object : CompareRepository by compare {
        override suspend fun setTagIds(tagIds: List<Long>): Unit = throw DomainError.Storage(SYNTHETIC_WRITE_FAILURE)

        override suspend fun setPeriod(period: InsightsPeriod): Unit =
            throw DomainError.Storage(SYNTHETIC_WRITE_FAILURE)
    }

    @Test
    fun `a core error shows the error state and retry loads the comparison again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : CompareRepository by compare {
                override fun compare(tagIds: List<Long>, range: DateRange): Flow<TagComparison> =
                    failure.guard(compare.compare(tagIds, range))
            }
        val viewModel = started(guarded)
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()

        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(listOf(COFFEE, SNACKS), viewModel.state.value.rows.map { it.tag })
    }

    @Test
    fun `refused tag writes report their error code and keep the saved tags`() = runTest(dispatcher) {
        val viewModel = started(refusing())

        viewModel.events.test {
            viewModel.removeTag(COFFEE.id)
            advanceUntilIdle()
            assertEquals(CompareEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())

            viewModel.openPicker()
            viewModel.pickerToggle(GRAB.id)
            viewModel.confirmPicker()
            advanceUntilIdle()
            assertEquals(CompareEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(listOf(COFFEE.id, SNACKS.id), compare.saved.value.tagIds)
    }

    @Test
    fun `refused period writes report their error code and keep the saved period`() = runTest(dispatcher) {
        val viewModel = started(refusing())

        viewModel.events.test {
            viewModel.setRange(InsightsRange.ThreeMonths)
            advanceUntilIdle()
            assertEquals(CompareEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())

            viewModel.setCustomRange(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-03-31"))
            advanceUntilIdle()
            assertEquals(CompareEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(InsightsPeriod(InsightsRange.All), compare.saved.value.period)
    }

    @Test
    fun `the scrubbed trend month survives process death and a tap on it clears it`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        started(handle = handle).selectTrendPoint(SCRUBBED_MONTH)
        advanceUntilIdle()

        val restored = started(handle = handle.afterProcessDeath())
        assertEquals(SCRUBBED_MONTH, restored.state.value.trendPoint)

        restored.selectTrendPoint(null)
        advanceUntilIdle()
        assertEquals(null, restored.state.value.trendPoint)
    }

    @Test
    fun `the open picker draft and the custom range dialog survive process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val viewModel = started(handle = handle)
        viewModel.openPicker()
        viewModel.pickerToggle(GRAB.id)
        viewModel.pickerQuery("gr")
        advanceUntilIdle()

        val picker = started(handle = handle.afterProcessDeath()).state.value
        assertEquals(CompareDialog.Picker, picker.dialog)
        assertEquals(listOf(COFFEE.id, SNACKS.id, GRAB.id), picker.picker?.selected)
        assertEquals("gr", picker.picker?.query)

        val custom = SavedStateHandle()
        started(handle = custom).setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(CompareDialog.CustomRange, started(handle = custom.afterProcessDeath()).state.value.dialog)
    }
}
