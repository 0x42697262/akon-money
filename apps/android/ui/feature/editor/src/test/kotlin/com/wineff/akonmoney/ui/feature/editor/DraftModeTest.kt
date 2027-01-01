package com.wineff.akonmoney.ui.feature.editor

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val DRAFT_CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), ZoneOffset.UTC)
private val HEADER_DATE = LocalDate.of(2026, 12, 28)
private val NEW_ROW = DraftTarget(requestKey = "scan-1")
private val ROW_THREE = DraftTarget(requestKey = "scan-1", rowId = 3, position = 2, count = 10)
private val USD_RATE = ExchangeRate("58.10", RateOrigin.Ecb, HEADER_DATE)

class DraftModeTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses = FakeExpenseRepository()
    private val currency = FakeCurrencyRepository(rates = mapOf("USD" to RateResolution.Resolved(USD_RATE)))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun add(seed: ExpenseSeed, target: DraftTarget?, saved: SavedStateHandle = SavedStateHandle()) =
        AddViewModel(
            saved,
            seed,
            expenses,
            FakeTagRepository(),
            currency,
            FakePreferencesRepository(),
            DRAFT_CLOCK,
            target,
        )

    private fun edit(seed: ExpenseSeed, target: DraftTarget, saved: SavedStateHandle = SavedStateHandle()) =
        EditViewModel(
            saved,
            null,
            seed,
            expenses,
            FakeTagRepository(),
            currency,
            FakePreferencesRepository(),
            DRAFT_CLOCK,
            target,
        )

    private fun TestScope.collecting(viewModel: AddViewModel) = backgroundScope.launch { viewModel.state.collect {} }

    private fun TestScope.collecting(viewModel: EditViewModel) = backgroundScope.launch { viewModel.state.collect {} }

    @Test
    fun `the quick add sheet in draft mode returns the row instead of saving it`() = runTest(dispatcher) {
        val viewModel = add(ExpenseSeed(date = HEADER_DATE), NEW_ROW)
        collecting(viewModel)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.draftMode)
        assertEquals(HEADER_DATE, viewModel.state.value.draft?.date)
        "16+5".forEach { char ->
            viewModel.onKey(if (char == '+') KeypadKey.Operator(EditorConstants.PLUS) else KeypadKey.Digit(char))
        }
        viewModel.setNote("Halo-halo")
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.save()
            val returned = assertIs<EditorEvent.DraftReturned>(awaitItem()).result
            assertEquals(NEW_ROW, returned.target)
            assertEquals(2_100L, returned.amountMinor)
            assertEquals("Halo-halo", returned.seed.note)
            assertEquals(HEADER_DATE, returned.seed.date)
            assertEquals(false, returned.deleted)
        }
        assertTrue(expenses.items.value.isEmpty(), "nothing was written")
    }

    @Test
    fun `a new draft row expanded from quick add with typed text asks before it is dropped`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed(expression = "120", date = HEADER_DATE, note = "Halo-halo"), NEW_ROW)
        collecting(viewModel)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.dirty, "the text typed in the sheet is not lost without a prompt")
    }

    @Test
    fun `delete row is offered on a scanned row, never on a new one`() = runTest(dispatcher) {
        val added = edit(ExpenseSeed("120", "PHP", HEADER_DATE, LocalTime.NOON, note = "Halo-halo"), NEW_ROW)
        val scanned = edit(ExpenseSeed("45", "PHP", HEADER_DATE, LocalTime.NOON, note = "LECHE FLN"), ROW_THREE)
        collecting(added)
        collecting(scanned)
        advanceUntilIdle()
        assertEquals(false, added.state.value.hasMenu)
        assertEquals(true, scanned.state.value.hasMenu)
    }

    @Test
    fun `an empty new draft row closes without a prompt`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed(date = HEADER_DATE), NEW_ROW)
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.dirty)
    }

    @Test
    fun `outside draft mode the sheet still saves`() = runTest(dispatcher) {
        val viewModel = add(ExpenseSeed(expression = "45"), null)
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.draftMode)
        viewModel.events.test {
            viewModel.save()
            assertIs<EditorEvent.Saved>(awaitItem())
        }
        assertEquals(1, expenses.items.value.size)
    }

    @Test
    fun `edit expense in draft mode returns the edited row with the note exactly as typed`() = runTest(dispatcher) {
        val seed = ExpenseSeed("390", "PHP", HEADER_DATE, LocalTime.of(19, 42), listOf(1L), "Kusina Verde · CHKN ADOBO")
        val viewModel = edit(seed, ROW_THREE)
        collecting(viewModel)
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals(ROW_THREE, state.target)
        assertEquals(false, state.dirty)
        viewModel.setNote("Chicken adobo")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.dirty)
        viewModel.events.test {
            viewModel.save()
            val returned = assertIs<EditorEvent.DraftReturned>(awaitItem()).result
            assertEquals(ROW_THREE, returned.target)
            assertEquals("Chicken adobo", returned.seed.note)
            assertEquals(39_000L, returned.amountMinor)
            assertEquals(listOf(1L), returned.seed.tagIds)
        }
        assertTrue(expenses.items.value.isEmpty(), "nothing was written")
    }

    @Test
    fun `a foreign row comes back with the rate the editor resolved`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed("12", "USD", HEADER_DATE, LocalTime.NOON), ROW_THREE)
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.save()
            val returned: DraftResult = assertIs<EditorEvent.DraftReturned>(awaitItem()).result
            assertEquals(USD_RATE, returned.rate)
            assertEquals("USD", returned.seed.currencyCode)
        }
    }

    @Test
    fun `a fetched or stored rate comes back as not typed`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed("12", "USD", HEADER_DATE, LocalTime.NOON), ROW_THREE)
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.save()
            assertEquals(false, assertIs<EditorEvent.DraftReturned>(awaitItem()).result.rateTyped)
        }
    }

    @Test
    fun `a rate typed in this editor comes back as typed`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed("12", "USD", HEADER_DATE, LocalTime.NOON), ROW_THREE)
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_200)
        viewModel.confirmManualRate("60")
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.save()
            val returned = assertIs<EditorEvent.DraftReturned>(awaitItem()).result
            assertEquals(ExchangeRate("60", RateOrigin.Manual, HEADER_DATE), returned.rate)
            assertEquals(true, returned.rateTyped)
        }
    }

    @Test
    fun `delete row in draft mode returns a deletion and writes nothing`() = runTest(dispatcher) {
        val viewModel = edit(ExpenseSeed("45", "PHP", HEADER_DATE, LocalTime.NOON), ROW_THREE)
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.delete()
            val returned = assertIs<EditorEvent.DraftReturned>(awaitItem()).result
            assertTrue(returned.deleted)
            assertEquals(ROW_THREE, returned.target)
        }
    }

    @Test
    fun `a draft row survives process death`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = edit(ExpenseSeed("45", "PHP", HEADER_DATE, LocalTime.NOON, note = "LECHE FLN"), ROW_THREE, saved)
        collecting(first)
        advanceUntilIdle()
        first.setNote("Leche flan")
        advanceUntilIdle()
        val restored = edit(ExpenseSeed("45", "PHP", HEADER_DATE, LocalTime.NOON, note = "LECHE FLN"), ROW_THREE, saved)
        collecting(restored)
        advanceUntilIdle()
        assertEquals("Leche flan", restored.state.first { it.draft != null }.draft?.note)
        assertTrue(restored.state.value.dirty)
    }
}
