package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.CompareCall
import com.wineff.akonmoney.ui.feature.insights.FakeCompareRepository
import com.wineff.akonmoney.ui.feature.insights.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.insights.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.insights.FakeTagRepository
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
private val TODAY: LocalDate = LocalDate.parse("2026-11-14")

class CompareViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val compare = FakeCompareRepository(comparisonOf = { sampleComparison(it.tagIds) })
    private val tags = FakeTagRepository(COMPARE_TAGS)
    private val preferences = FakePreferencesRepository(Preferences(categories = listOf("Transport", "Food")))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): CompareViewModel {
        val viewModel = CompareViewModel(handle, compare, tags, preferences, FakeCurrencyRepository(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun CompareViewModel.pick(vararg ids: Long) {
        openPicker()
        ids.forEach(::pickerToggle)
        confirmPicker()
    }

    @Test
    fun `fewer than two tags is the empty state and skips the engine`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertTrue(viewModel.state.value.empty)
        assertEquals(InsightsPeriod(InsightsRange.All), viewModel.state.value.period)

        viewModel.pick(COFFEE.id)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(COFFEE), state.selected)
        assertTrue(state.empty)
        assertEquals(emptyList(), state.rows)
        assertNull(state.trend)
        assertEquals(emptyList(), compare.calls)
    }

    @Test
    fun `picking tags compares them over all time, sorted by total`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.pick(COFFEE.id, SNACKS.id, EATING_OUT.id)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertFalse(state.empty)
        assertEquals(listOf(COFFEE, SNACKS, EATING_OUT), state.selected)
        assertEquals(CompareCall(listOf(COFFEE.id, SNACKS.id, EATING_OUT.id), DateRange()), compare.calls.last())
        assertEquals(listOf(EATING_OUT, COFFEE, SNACKS), state.rows.map { it.tag })
        assertEquals(
            CompareRowUi(EATING_OUT, "₱9,871", "₱1,410", 7, "25%", (987_050.0 / 4_000_000.0 * 100.0 / 100.0).toFloat()),
            state.rows.first(),
        )
        val trend = assertNotNull(state.trend)
        assertEquals(SAMPLE_MONTHS, trend.months)
        assertEquals(listOf(EATING_OUT, COFFEE, SNACKS), trend.series.map { it.tag })
        assertEquals("₱2,400", trend.series.first().texts[1])
    }

    @Test
    fun `removing a chip and the picker write the selection, and a new screen reads it back`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.pick(GRAB.id, COFFEE.id, SNACKS.id)
        advanceUntilIdle()
        assertEquals(listOf(GRAB.id, COFFEE.id, SNACKS.id), compare.saved.value.tagIds)

        viewModel.removeTag(COFFEE.id)
        advanceUntilIdle()
        assertEquals(listOf(GRAB.id, SNACKS.id), compare.saved.value.tagIds)

        val reopened = started()
        assertEquals(listOf(GRAB, SNACKS), reopened.state.value.selected)
        assertEquals(listOf(GRAB, SNACKS), reopened.state.value.rows.map { it.tag })
    }

    @Test
    fun `back from the picker keeps the earlier selection`() = runTest(dispatcher) {
        compare.saved.value = CompareSelection(listOf(COFFEE.id, SNACKS.id))
        val viewModel = started()

        viewModel.openPicker()
        advanceUntilIdle()
        assertEquals(CompareDialog.Picker, viewModel.state.value.dialog)
        assertEquals(listOf(COFFEE.id, SNACKS.id), viewModel.state.value.picker?.selected)
        assertEquals(
            listOf(
                TagGroup("Transport", listOf(GRAB)),
                TagGroup("Food", listOf(COFFEE, EATING_OUT, GROCERIES, SNACKS)),
            ),
            viewModel.state.value.groups.take(2),
        )
        viewModel.pickerToggle(EATING_OUT.id)
        viewModel.pickerRemove(COFFEE.id)
        viewModel.dismissDialog()
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertEquals(listOf(COFFEE.id, SNACKS.id), compare.saved.value.tagIds)
    }

    @Test
    fun `deleted tags drop out of the comparison but stay in the saved value`() = runTest(dispatcher) {
        compare.saved.value = CompareSelection(listOf(99L, COFFEE.id, SNACKS.id))
        val viewModel = started()

        assertEquals(listOf(COFFEE, SNACKS), viewModel.state.value.selected)
        assertEquals(listOf(COFFEE.id, SNACKS.id), compare.calls.last().tagIds)
        assertEquals(listOf(99L, COFFEE.id, SNACKS.id), compare.saved.value.tagIds)
    }

    @Test
    fun `changing the period saves it and reruns the comparison over the new range`() = runTest(dispatcher) {
        compare.saved.value = CompareSelection(listOf(COFFEE.id, SNACKS.id))
        val viewModel = started()

        viewModel.setRange(InsightsRange.ThreeMonths)
        advanceUntilIdle()

        assertEquals(InsightsPeriod(InsightsRange.ThreeMonths), compare.saved.value.period)
        assertEquals(DateRange(LocalDate.parse("2026-09-01"), TODAY), compare.calls.last().range)
        assertEquals(InsightsRange.ThreeMonths, viewModel.state.value.period.range)
        assertEquals(LocalDate.parse("2026-09-01"), viewModel.state.value.from)
    }

    @Test
    fun `custom opens the date dialog and saves the picked span in order`() = runTest(dispatcher) {
        compare.saved.value = CompareSelection(listOf(COFFEE.id, SNACKS.id))
        val viewModel = started()

        viewModel.setRange(InsightsRange.Custom)
        advanceUntilIdle()
        assertEquals(CompareDialog.CustomRange, viewModel.state.value.dialog)
        assertEquals(InsightsRange.All, compare.saved.value.period.range)

        val march = LocalDate.parse("2026-03-31")
        val january = LocalDate.parse("2026-01-01")
        viewModel.setCustomRange(march, january)
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertEquals(InsightsPeriod(InsightsRange.Custom, january, march), compare.saved.value.period)
        assertEquals(DateRange(january, march), compare.calls.last().range)
    }

    @Test
    fun `a single month has the table but no trend chart`() = runTest(dispatcher) {
        compare.comparisonOf = { sampleComparison(it.tagIds, SAMPLE_MONTHS.takeLast(1)) }
        compare.saved.value = CompareSelection(listOf(COFFEE.id, SNACKS.id), InsightsPeriod(InsightsRange.ThisMonth))
        val viewModel = started()

        assertEquals(2, viewModel.state.value.rows.size)
        assertNull(viewModel.state.value.trend)
    }
}
