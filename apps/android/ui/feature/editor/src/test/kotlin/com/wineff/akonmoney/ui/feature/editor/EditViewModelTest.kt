package com.wineff.akonmoney.ui.feature.editor

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.editor.edit.EditState
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-14T12:31:00Z"), ZoneOffset.UTC)
private val TODAY = LocalDate.of(2026, 11, 14)
private const val GRAB_ID = 2814L

class EditViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses = FakeExpenseRepository(listOf(expense(GRAB_ID, 24_500, "Grab to office", TRANSPORT)))
    private val preferences = FakePreferencesRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a core error shows the error state and retry loads the form again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeTagRepository()
        val tags =
            object : TagRepository by fake {
                override fun tags(): Flow<List<Tag>> = failure.guard(fake.tags())
            }
        val viewModel =
            EditViewModel(
                SavedStateHandle(),
                GRAB_ID,
                null,
                expenses,
                tags,
                FakeCurrencyRepository(),
                preferences,
                CLOCK,
            )
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun viewModel(id: Long? = GRAB_ID, seed: ExpenseSeed? = null) = EditViewModel(
        SavedStateHandle(),
        id,
        seed,
        expenses,
        FakeTagRepository(),
        FakeCurrencyRepository(),
        preferences,
        CLOCK,
    )

    private fun TestScope.collecting(viewModel: EditViewModel) {
        backgroundScope.launch { viewModel.state.collect {} }
    }

    private suspend fun EditViewModel.loaded(): EditState = state.first { it.load != LoadState.Loading }

    @Test
    fun `the edit form offers the core's suggestions for its note beside the chosen tags`() = runTest(dispatcher) {
        val tags =
            FakeTagRepository(
                suggestions =
                mapOf(
                    "Grab to office" to
                        listOf(
                            TagSuggestion(TRANSPORT.id, TagReason.SameItem(TODAY)),
                            TagSuggestion(COFFEE.id, TagReason.TagName),
                        ),
                ),
            )
        val viewModel =
            EditViewModel(
                SavedStateHandle(),
                GRAB_ID,
                null,
                expenses,
                tags,
                FakeCurrencyRepository(),
                preferences,
                CLOCK,
            )
        collecting(viewModel)
        viewModel.loaded()
        advanceUntilIdle()
        assertEquals(listOf(TRANSPORT), viewModel.state.value.selectedTags)
        assertEquals(listOf(COFFEE), viewModel.state.value.suggestedTags, "a chosen tag is not offered again")
        assertEquals(listOf(TagQuery("Grab to office", excludeExpenseId = GRAB_ID)), tags.asked)
        viewModel.toggleTag(COFFEE.id)
        advanceUntilIdle()
        assertEquals(listOf(TRANSPORT, COFFEE), viewModel.state.value.selectedTags)
        assertTrue(viewModel.state.value.suggestedTags.isEmpty())
    }

    @Test
    fun `loads the expense into a clean draft`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        val state = viewModel.state.value
        val draft = requireNotNull(state.draft)
        assertEquals("245.00", draft.expression)
        assertEquals("Grab to office", draft.note)
        assertEquals(TODAY, draft.date)
        assertEquals(LocalTime.of(8, 5), draft.time)
        assertEquals(listOf(TRANSPORT), state.selectedTags)
        assertEquals(GRAB_ID, state.info?.id)
        assertFalse(state.isNew)
        assertFalse(state.dirty)
        assertTrue(state.canSave)
        assertFalse(state.showTransactionIds)
    }

    @Test
    fun `the tag picker edits the selection only on done`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.openTagPicker()
        viewModel.pickerToggle(FOOD.id)
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertEquals(listOf(TRANSPORT), viewModel.state.value.selectedTags)
        assertFalse(viewModel.state.value.dirty)

        viewModel.openTagPicker()
        viewModel.pickerToggle(FOOD.id)
        viewModel.pickerToggle(TRANSPORT.id)
        viewModel.pickerToggle(TRANSPORT.id)
        viewModel.confirmTags()
        advanceUntilIdle()
        assertEquals(listOf(FOOD, TRANSPORT), viewModel.state.value.selectedTags)
        assertTrue(viewModel.state.value.dirty)
    }

    @Test
    fun `the transaction id line follows the preference`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(showTransactionIds = true)
        val state = viewModel().loaded()

        assertTrue(state.showTransactionIds)
    }

    @Test
    fun `editing marks the draft dirty and back asks before discarding`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setNote("Grab home")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.dirty)

        viewModel.back()
        advanceUntilIdle()
        assertEquals(EditorDialog.Discard, viewModel.state.value.dialog)

        viewModel.dismissDialog()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)

        viewModel.events.test {
            viewModel.back()
            advanceUntilIdle()
            viewModel.discard()
            assertEquals(EditorEvent.Close, awaitItem())
        }
    }

    @Test
    fun `undoing an edit makes the draft clean again`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.removeTag(TRANSPORT.id)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.dirty)

        viewModel.toggleTag(TRANSPORT.id)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.dirty)
    }

    @Test
    fun `back without changes closes at once`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.back()
            assertEquals(EditorEvent.Close, awaitItem())
        }
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `typed amounts are filtered and evaluated`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setExpression("1a2b0+35*2")
        advanceUntilIdle()

        assertEquals("120+35*2", viewModel.state.value.draft?.expression)
        assertEquals(AmountPreview.Value(19_000, "₱190.00"), viewModel.state.value.amount)

        viewModel.setExpression("")
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canSave)
    }

    @Test
    fun `save updates the expense and reports it`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.setNote("Grab home")
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.save()
            assertIs<EditorEvent.Saved>(awaitItem())
        }
        val (id, draft) = expenses.updated.single()
        assertEquals(GRAB_ID, id)
        assertEquals("Grab home", draft.notes)
        assertEquals(DraftAmount.Expression("245.00"), draft.amount)
        assertEquals(listOf(TRANSPORT.id), draft.tagIds)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.dirty)
    }

    @Test
    fun `delete removes the expense and hands it over for undo`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.delete()
            val event = assertIs<EditorEvent.Deleted>(awaitItem())
            assertEquals(GRAB_ID, event.expense.id)
        }
        assertTrue(expenses.items.value.isEmpty())
    }

    @Test
    fun `duplicate opens the add sheet with the same values but a fresh date`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.duplicate()
            val seed = assertIs<EditorEvent.Duplicate>(awaitItem()).seed
            assertEquals("245.00", seed.expression)
            assertEquals("Grab to office", seed.note)
            assertEquals(listOf(TRANSPORT.id), seed.tagIds)
            assertEquals("PHP", seed.currencyCode)
            assertNull(seed.date)
            assertNull(seed.time)
        }
    }

    @Test
    fun `a missing expense reports an error and closes`() = runTest(dispatcher) {
        val viewModel = viewModel(id = 9_999)

        viewModel.events.test {
            assertEquals(EditorEvent.Error(ErrorCode.NotFound), awaitItem())
            assertEquals(EditorEvent.Close, awaitItem())
        }
    }

    @Test
    fun `a new form from the sheet is dirty and saving creates`() = runTest(dispatcher) {
        val seed = ExpenseSeed(expression = "245", note = "Taxi", date = TODAY, time = LocalTime.of(9, 0))
        val viewModel = viewModel(id = null, seed = seed)
        collecting(viewModel)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.isNew)
        assertTrue(state.dirty)
        assertNull(state.info)

        viewModel.events.test {
            viewModel.save()
            assertIs<EditorEvent.Saved>(awaitItem())
        }
        assertEquals("Taxi", expenses.created.single().notes)
    }

    @Test
    fun `an empty new form is clean`() = runTest(dispatcher) {
        val state = viewModel(id = null, seed = ExpenseSeed()).loaded()

        assertFalse(state.dirty)
        assertFalse(state.canSave)
    }

    @Test
    fun `an expense with a provisional rate shows rate pending on its conversion line`() = runTest(dispatcher) {
        val pendingId = 2815L
        expenses.items.value +=
            expense(pendingId, 2_000, "Netflix", currency = USD).copy(
                mainAmountMinor = 127_626,
                exchangeRate = "63.813",
                rateSource = RateOrigin.EcbProvisional,
                rateDate = TODAY,
            )
        val viewModel = viewModel(pendingId)
        collecting(viewModel)
        advanceUntilIdle()

        assertEquals(
            Conversion("₱1,276.26", "63.813", missing = false, pending = true),
            viewModel.state.value.conversion,
        )
    }
}
