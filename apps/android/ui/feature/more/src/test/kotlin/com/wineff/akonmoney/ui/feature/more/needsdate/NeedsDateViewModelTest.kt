package com.wineff.akonmoney.ui.feature.more.needsdate

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val PICKED_DAY = LocalDate.parse("2026-07-08")

class NeedsDateViewModelTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `lists each row with its amount, tags, note and saved text`() = runTest(dispatcher) {
        val viewModel = NeedsDateViewModel(SavedStateHandle(), FakeDateRepair())
        backgroundScope.launch { viewModel.state.collect {} }

        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals(
            UndatedRow(4, "$12.50", listOf("Travel", "Coffee"), "Airport taxi", "+12026-07-08"),
            state.rows.first(),
        )
        assertEquals(listOf(4L, 9L, 11L), state.rows.map { it.id })
    }

    @Test
    fun `nothing to repair is the empty state`() = runTest(dispatcher) {
        val viewModel = NeedsDateViewModel(SavedStateHandle(), FakeDateRepair(emptyList()))
        backgroundScope.launch { viewModel.state.collect {} }

        assertEquals(LoadState.Empty, viewModel.state.value.load)
    }

    @Test
    fun `a core error is the error state and retry loads the rows`() = runTest(dispatcher) {
        val repair = FakeDateRepair().apply { failure.failing = true }
        val viewModel = NeedsDateViewModel(SavedStateHandle(), repair)
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(LoadState.Error, viewModel.state.value.load)

        repair.failure.failing = false
        viewModel.retry()

        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `the picked row survives process death and dismiss clears it`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = NeedsDateViewModel(handle, FakeDateRepair())
        backgroundScope.launch { first.state.collect {} }

        first.pickDate(9)
        assertEquals(NeedsDateDialog.PickDate(9), first.state.value.dialog)

        val second = NeedsDateViewModel(handle.afterProcessDeath(), FakeDateRepair())
        backgroundScope.launch { second.state.collect {} }
        assertEquals(NeedsDateDialog.PickDate(9), second.state.value.dialog)

        second.dismiss()
        assertNull(second.state.value.dialog)
    }

    @Test
    fun `saving a date sets it on the picked row, which then leaves the list`() = runTest(dispatcher) {
        val repair = FakeDateRepair()
        val viewModel = NeedsDateViewModel(SavedStateHandle(), repair)
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.events.test {
            viewModel.pickDate(4)
            viewModel.setDate(PICKED_DAY)

            assertEquals(NeedsDateEvent.Saved, awaitItem())
        }
        assertEquals(listOf(4L to PICKED_DAY), repair.saved)
        assertEquals(listOf(9L, 11L), viewModel.state.value.rows.map { it.id })
        assertNull(viewModel.state.value.dialog)
        assertEquals(false, viewModel.state.value.saving)
    }

    @Test
    fun `a failed save keeps the row and says so`() = runTest(dispatcher) {
        val repair = FakeDateRepair().apply { failSaves = true }
        val viewModel = NeedsDateViewModel(SavedStateHandle(), repair)
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.events.test {
            viewModel.pickDate(4)
            viewModel.setDate(PICKED_DAY)

            assertEquals(NeedsDateEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertTrue(viewModel.state.value.rows.any { it.id == 4L })
        assertEquals(false, viewModel.state.value.saving)
    }

    @Test
    fun `a date without a picked row saves nothing`() = runTest(dispatcher) {
        val repair = FakeDateRepair()
        val viewModel = NeedsDateViewModel(SavedStateHandle(), repair)
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.setDate(PICKED_DAY)

        assertEquals(emptyList(), repair.saved)
    }

    @Test
    fun `a picked row that was dated elsewhere opens no dialog`() = runTest(dispatcher) {
        val repair = FakeDateRepair()
        val viewModel = NeedsDateViewModel(SavedStateHandle(), repair)
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.pickDate(11)
        repair.rows.value = repair.rows.value.filterNot { it.id == 11L }

        assertNull(viewModel.state.value.dialog)
    }
}
