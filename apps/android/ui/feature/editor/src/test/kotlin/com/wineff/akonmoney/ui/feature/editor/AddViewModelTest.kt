package com.wineff.akonmoney.ui.feature.editor

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.editor.add.AddState
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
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
private val USD_RATE = ExchangeRate("63.813", RateOrigin.Ecb, TODAY)

private const val CORE_CONVERTED_MINOR = 123_456L

class AddViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses =
        FakeExpenseRepository(
            listOf(
                expense(1, 24_500, "Grab to office", TRANSPORT, spentAt = "2026-11-14T08:05:00Z"),
                expense(2, 18_900, "Jollibee", FOOD, spentAt = "2026-11-13T12:20:00Z"),
                expense(3, 24_500, "Grab to office", TRANSPORT, spentAt = "2026-11-12T08:05:00Z"),
            ),
        )
    private var currency =
        FakeCurrencyRepository(
            rates =
            mapOf(
                "USD" to RateResolution.Resolved(USD_RATE),
                "AED" to RateResolution.NeedsManualRate(ExchangeRate("15.58", RateOrigin.Manual, TODAY)),
            ),
        )

    private val preferences = FakePreferencesRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a core error shows the error state and retry loads the sheet again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : CurrencyRepository by currency {
                override fun mainCurrency(): Flow<Currency> = failure.guard(currency.mainCurrency())
            }
        val viewModel =
            AddViewModel(SavedStateHandle(), ExpenseSeed(), expenses, FakeTagRepository(), guarded, preferences, CLOCK)
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `a failing recent list shows the error state instead of crashing`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : ExpenseRepository by expenses {
                override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> =
                    failure.guard(expenses.expenses(query))
            }
        val viewModel =
            AddViewModel(SavedStateHandle(), ExpenseSeed(), guarded, FakeTagRepository(), currency, preferences, CLOCK)
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun viewModel(seed: ExpenseSeed = ExpenseSeed()) = AddViewModel(
        SavedStateHandle(),
        seed,
        expenses,
        FakeTagRepository(),
        currency,
        preferences,
        CLOCK,
    )

    private fun TestScope.collecting(viewModel: AddViewModel) {
        backgroundScope.launch { viewModel.state.collect {} }
    }

    private suspend fun AddViewModel.loaded(): AddState = state.first { it.load != LoadState.Loading }

    private fun AddViewModel.type(keys: String) {
        keys.forEach { char ->
            onKey(
                when (char) {
                    '(' -> KeypadKey.Parenthesis
                    '.' -> KeypadKey.Point
                    in EditorConstants.OPERATORS -> KeypadKey.Operator(char)
                    else -> KeypadKey.Digit(char)
                },
            )
        }
    }

    @Test
    fun `starts empty in the main currency on today with save disabled`() = runTest(dispatcher) {
        val state = viewModel().loaded()

        val draft = requireNotNull(state.draft)
        assertEquals("", draft.expression)
        assertEquals(PHP, draft.currency)
        assertEquals(TODAY, draft.date)
        assertEquals(LocalTime.of(12, 31), draft.time)
        assertEquals(DateChoice.Today, state.dateChoice)
        assertEquals(AmountPreview.Empty, state.amount)
        assertFalse(state.canSave)
        assertFalse(state.showResult)
        assertNull(state.conversion)
    }

    @Test
    fun `typing an expression evaluates it live and enables save`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("120+35×2")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals("120+35×2", state.draft?.expression)
        assertEquals(AmountPreview.Value(19_000, "₱190.00"), state.amount)
        assertTrue(state.showResult)
        assertTrue(state.canSave)
    }

    @Test
    fun `an unfinished expression keeps save disabled`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("12+")
        advanceUntilIdle()

        assertEquals("12+", viewModel.state.value.draft?.expression)
        assertIs<AmountPreview.Invalid>(viewModel.state.value.amount)
        assertFalse(viewModel.state.value.canSave)
    }

    @Test
    fun `a zero amount keeps save disabled`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("0")
        advanceUntilIdle()

        assertEquals(AmountPreview.Value(0, "₱0.00"), viewModel.state.value.amount)
        assertFalse(viewModel.state.value.canSave)
    }

    @Test
    fun `backspace removes the last key`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("245")
        viewModel.onKey(KeypadKey.Backspace)
        advanceUntilIdle()

        assertEquals("24", viewModel.state.value.draft?.expression)
    }

    @Test
    fun `while a note is typed the core's suggestions go first in the row after a pause`() = runTest(dispatcher) {
        val tags =
            FakeTagRepository(
                suggestions =
                mapOf(
                    "Meralco" to listOf(TagSuggestion(COFFEE.id, TagReason.LearnedPayee("Meralco", 3))),
                    "Meralco bill" to
                        listOf(
                            TagSuggestion(TRANSPORT.id, TagReason.TagName),
                            TagSuggestion(COFFEE.id, TagReason.SameItem(TODAY)),
                        ),
                ),
            )
        val viewModel = AddViewModel(SavedStateHandle(), ExpenseSeed(), expenses, tags, currency, preferences, CLOCK)
        collecting(viewModel)
        viewModel.loaded()
        viewModel.setNote("M")
        viewModel.setNote("Mer")
        viewModel.setNote("Meralco")
        advanceTimeBy(EditorConstants.SUGGEST_DEBOUNCE_MILLIS / 2)
        runCurrent()
        assertTrue(tags.asked.isEmpty(), "nothing is asked while typing")
        assertTrue(viewModel.state.value.suggestedIds.isEmpty())
        advanceUntilIdle()
        assertEquals(listOf(TagQuery("Meralco")), tags.asked)
        assertEquals(listOf(COFFEE, FOOD, TRANSPORT), viewModel.state.value.chipTags)
        assertEquals(setOf(COFFEE.id), viewModel.state.value.suggestedIds)
        assertTrue(viewModel.state.value.draft!!.tagIds.isEmpty(), "a suggestion is never picked for the user")

        viewModel.setNote("Meralco bill")
        advanceUntilIdle()
        assertEquals(
            listOf(COFFEE, TRANSPORT, FOOD),
            viewModel.state.value.chipTags,
            "a kept suggestion keeps its place",
        )
        assertEquals(setOf(COFFEE.id, TRANSPORT.id), viewModel.state.value.suggestedIds)

        viewModel.toggleTag(COFFEE.id)
        viewModel.setNote("")
        advanceUntilIdle()
        assertTrue(viewModel.state.value.suggestedIds.isEmpty())
        assertEquals(listOf(COFFEE.id), viewModel.state.value.draft!!.tagIds)
    }

    @Test
    fun `a payee's set of tags goes first in the row, ahead of the suggestions that kept their places`() =
        runTest(dispatcher) {
            val set = TagReason.LearnedPayee("Zed", 7, set = true)
            val tags =
                FakeTagRepository(
                    suggestions =
                    mapOf(
                        "Ze" to
                            listOf(
                                TagSuggestion(COFFEE.id, TagReason.TagName),
                                TagSuggestion(TRANSPORT.id, TagReason.SameItem(TODAY)),
                            ),
                        "Zed" to
                            listOf(
                                TagSuggestion(FOOD.id, set),
                                TagSuggestion(TRANSPORT.id, set),
                                TagSuggestion(COFFEE.id, TagReason.Similar("Zed")),
                            ),
                    ),
                )
            val viewModel =
                AddViewModel(SavedStateHandle(), ExpenseSeed(), expenses, tags, currency, preferences, CLOCK)
            collecting(viewModel)
            viewModel.loaded()
            viewModel.setNote("Ze")
            advanceUntilIdle()
            assertEquals(listOf(COFFEE, TRANSPORT, FOOD), viewModel.state.value.chipTags)

            viewModel.setNote("Zed")
            advanceUntilIdle()
            assertEquals(listOf(FOOD, TRANSPORT, COFFEE), viewModel.state.value.chipTags)
            assertEquals(setOf(FOOD.id, TRANSPORT.id, COFFEE.id), viewModel.state.value.suggestedIds)
            assertTrue(viewModel.state.value.draft!!.tagIds.isEmpty(), "a set is never picked for the user")
        }

    @Test
    fun `a note used before pre-selects its tags`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setNote("grab to office")
        advanceUntilIdle()

        assertEquals(listOf(TRANSPORT.id), viewModel.state.value.draft?.tagIds)
    }

    @Test
    fun `a note does not override tags the user already picked`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.toggleTag(COFFEE.id)
        viewModel.setNote("Grab to office")
        advanceUntilIdle()

        assertEquals(listOf(COFFEE.id), viewModel.state.value.draft?.tagIds)
    }

    @Test
    fun `notes are capped at 64 characters`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setNote("x".repeat(EditorConstants.NOTE_MAX_LENGTH + 10))
        advanceUntilIdle()

        assertEquals(EditorConstants.NOTE_MAX_LENGTH, viewModel.state.value.draft?.note?.length)
    }

    @Test
    fun `repeat lists distinct recent expenses and prefills the draft`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        val recent = viewModel.state.value.recent
        assertEquals(listOf("Grab to office", "Jollibee"), recent.map { it.note })
        assertEquals("₱245", recent.first().amountText)

        viewModel.repeat(recent.first())
        advanceUntilIdle()

        val draft = requireNotNull(viewModel.state.value.draft)
        assertEquals("245", draft.expression)
        assertEquals("Grab to office", draft.note)
        assertEquals(listOf(TRANSPORT.id), draft.tagIds)
        assertTrue(viewModel.state.value.canSave)
    }

    @Test
    fun `the tag picker applies picks in picking order only on done`() = runTest(dispatcher) {
        val viewModel = viewModel(ExpenseSeed(tagIds = listOf(TRANSPORT.id)))
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.openTagPicker()
        advanceUntilIdle()
        assertEquals(EditorDialog.TagPicker, viewModel.state.value.dialog)
        assertEquals(listOf(TRANSPORT.id), viewModel.tagPicker.value?.selected)
        viewModel.pickerQuery("co")
        viewModel.pickerToggle(COFFEE.id)
        viewModel.pickerToggle(FOOD.id)
        advanceUntilIdle()
        assertEquals(listOf(TRANSPORT.id), viewModel.state.value.draft?.tagIds)

        viewModel.confirmTags()
        advanceUntilIdle()
        assertEquals(listOf(TRANSPORT.id, COFFEE.id, FOOD.id), viewModel.state.value.draft?.tagIds)
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.tagPicker.value)
    }

    @Test
    fun `closing the tag picker without done keeps the earlier selection`() = runTest(dispatcher) {
        val viewModel = viewModel(ExpenseSeed(tagIds = listOf(FOOD.id)))
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.openTagPicker()
        viewModel.pickerToggle(FOOD.id)
        viewModel.pickerToggle(COFFEE.id)
        viewModel.pickerCategory("Food")
        viewModel.dismissDialog()
        advanceUntilIdle()

        assertEquals(listOf(FOOD.id), viewModel.state.value.draft?.tagIds)
        assertNull(viewModel.tagPicker.value)
        viewModel.openTagPicker()
        assertEquals(TagPickerState(listOf(FOOD.id)), viewModel.tagPicker.value)
    }

    @Test
    fun `tags picked in the sheet stop a typed note from replacing them`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.openTagPicker()
        viewModel.pickerToggle(COFFEE.id)
        viewModel.confirmTags()
        viewModel.setNote("Jollibee")
        advanceUntilIdle()

        assertEquals(listOf(COFFEE.id), viewModel.state.value.draft?.tagIds)
    }

    @Test
    fun `repeat chips follow the repeat label setting`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()
        assertEquals(
            listOf(RepeatChipLabel.FirstTag(TRANSPORT, "₱245"), RepeatChipLabel.FirstTag(FOOD, "₱189")),
            viewModel.state.value.recent.map { it.label },
        )

        preferences.prefs.value = Preferences(repeatLabel = RepeatLabel.Note)
        advanceUntilIdle()
        assertEquals(
            listOf(RepeatChipLabel.Note("Grab to office", "₱245"), RepeatChipLabel.Note("Jollibee", "₱189")),
            viewModel.state.value.recent.map { it.label },
        )
    }

    @Test
    fun `yesterday and today chips set the date`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.selectYesterday()
        advanceUntilIdle()
        assertEquals(DateChoice.Yesterday, viewModel.state.value.dateChoice)

        viewModel.setDate(TODAY.minusDays(5))
        advanceUntilIdle()
        assertEquals(DateChoice.Other, viewModel.state.value.dateChoice)

        viewModel.selectToday()
        advanceUntilIdle()
        assertEquals(DateChoice.Today, viewModel.state.value.dateChoice)
    }

    @Test
    fun `selected tags outside the most used list are shown first`() = runTest(dispatcher) {
        currency = FakeCurrencyRepository()
        val viewModel =
            AddViewModel(
                SavedStateHandle(),
                ExpenseSeed(tagIds = listOf(COFFEE.id)),
                expenses,
                FakeTagRepository(listOf(FOOD, TRANSPORT, COFFEE)),
                currency,
                FakePreferencesRepository(),
                CLOCK,
            )
        val state = viewModel.loaded()

        assertEquals(listOf(FOOD, TRANSPORT, COFFEE), state.chipTags)
        assertEquals(listOf("Food", "Other"), state.tagGroups.map { it.category })
    }

    @Test
    fun `the most-used chip count follows the preference`() = runTest(dispatcher) {
        val preferences = FakePreferencesRepository()
        preferences.setMostUsedTagCount(2)
        val viewModel =
            AddViewModel(
                SavedStateHandle(),
                ExpenseSeed(),
                expenses,
                FakeTagRepository(listOf(FOOD, TRANSPORT, COFFEE), used = listOf(COFFEE, FOOD, TRANSPORT)),
                currency,
                preferences,
                CLOCK,
            )
        collecting(viewModel)
        assertEquals(listOf(COFFEE, FOOD), viewModel.loaded().chipTags)

        preferences.setMostUsedTagCount(4)
        advanceUntilIdle()
        assertEquals(listOf(COFFEE, FOOD, TRANSPORT), viewModel.state.value.chipTags)
    }

    @Test
    fun `without usage history the chips fall back to tags in category order`() = runTest(dispatcher) {
        val viewModel =
            AddViewModel(
                SavedStateHandle(),
                ExpenseSeed(),
                expenses,
                FakeTagRepository(listOf(TRANSPORT, COFFEE, FOOD), used = listOf(TRANSPORT)),
                currency,
                FakePreferencesRepository(),
                CLOCK,
            )
        val state = viewModel.loaded()

        assertEquals(listOf(TRANSPORT, COFFEE, FOOD), state.chipTags)
    }

    @Test
    fun `a foreign currency shows the converted main-currency value and rate`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(USD)
        viewModel.type("12.50×2+4")
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(PHP, state.currencies.first())
        assertEquals(AmountPreview.Value(2_900, "$29.00"), state.amount)
        assertTrue(state.showResult)
        assertEquals(Conversion("₱1,850.58", "63.813", missing = false), state.conversion)
    }

    @Test
    fun `the conversion preview is what the core converts`() = runTest(dispatcher) {
        currency.convert = { CORE_CONVERTED_MINOR }
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        assertEquals(Conversion("₱1,234.56", "63.813", missing = false), viewModel.state.value.conversion)
        assertEquals(ConvertCall(1_000, "USD", "63.813", "PHP"), currency.conversions.last())
    }

    @Test
    fun `a conversion the core refuses shows as invalid instead of a number`() = runTest(dispatcher) {
        currency.convert = { throw DomainError.Validation(ErrorCode.ConversionRoundsToZero, "rounds to zero") }
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(USD)
        viewModel.type("0.01")
        advanceUntilIdle()

        assertEquals(
            Conversion(null, "63.813", missing = false, invalid = true),
            viewModel.state.value.conversion,
        )
    }

    @Test
    fun `the manual rate preview is what the core converts at the typed rate`() = runTest(dispatcher) {
        currency.convert = { CORE_CONVERTED_MINOR }
        val viewModel = viewModel()
        collecting(viewModel)
        backgroundScope.launch { viewModel.ratePreview.collect {} }
        advanceUntilIdle()
        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_000)
        viewModel.previewManualRate("64.5")
        advanceUntilIdle()

        assertEquals("₱1,234.56", viewModel.ratePreview.value)
        assertEquals(ConvertCall(1_000, "USD", "64.5", "PHP"), currency.conversions.last())
    }

    @Test
    fun `a typed rate the preview refuses is never stored`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        backgroundScope.launch { viewModel.ratePreview.collect {} }
        advanceUntilIdle()
        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_000)
        viewModel.previewManualRate("1e2")
        advanceUntilIdle()
        assertNull(viewModel.ratePreview.value)

        viewModel.confirmManualRate("1e2")
        advanceUntilIdle()
        assertTrue(currency.manualRates.isEmpty())
        assertIs<EditorDialog.ManualRate>(viewModel.state.value.dialog)
    }

    @Test
    fun `the stored manual rate is the text the preview converted`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        backgroundScope.launch { viewModel.ratePreview.collect {} }
        advanceUntilIdle()
        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_000)
        viewModel.previewManualRate(" 64.50 ")
        advanceUntilIdle()
        viewModel.confirmManualRate(" 64.50 ")
        advanceUntilIdle()

        assertEquals("64.50", currency.conversions.last().rate)
        assertEquals("64.50", currency.manualRates.single().third)
    }

    @Test
    fun `a manual rate the core refuses has no preview`() = runTest(dispatcher) {
        currency.convert = { throw DomainError.Validation(ErrorCode.ConversionRoundsToZero, "rounds to zero") }
        val viewModel = viewModel()
        collecting(viewModel)
        backgroundScope.launch { viewModel.ratePreview.collect {} }
        advanceUntilIdle()
        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_000)
        viewModel.previewManualRate("0.0000001")
        advanceUntilIdle()

        assertNull(viewModel.ratePreview.value)
    }

    @Test
    fun `main currency hides the conversion line`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("245")
        advanceUntilIdle()

        assertNull(viewModel.state.value.conversion)
        assertFalse(viewModel.state.value.showResult)
    }

    @Test
    fun `saving in the main currency creates the expense and reports it`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.type("120+35×2")
        viewModel.toggleTag(FOOD.id)
        viewModel.setNote("Lunch")
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.save()
            assertIs<EditorEvent.Saved>(awaitItem())
        }
        val draft = expenses.created.single()
        assertEquals(DraftAmount.Expression("120+35×2"), draft.amount)
        assertEquals(listOf(FOOD.id), draft.tagIds)
        assertEquals("Lunch", draft.notes)
        assertEquals("PHP", draft.currencyCode)
        assertNull(draft.rate)
        assertEquals(TODAY, draft.spentAt.toLocalDate())
    }

    @Test
    fun `a currency without a rate asks for one and saves after it is entered`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(AED)
        viewModel.type("150")
        advanceUntilIdle()
        assertEquals(Conversion(null, null, missing = true), viewModel.state.value.conversion)

        viewModel.save()
        advanceUntilIdle()

        val dialog = assertIs<EditorDialog.ManualRate>(viewModel.state.value.dialog)
        assertEquals(AED, dialog.currency)
        assertEquals("15.58", dialog.initial)
        assertEquals(15_000L, dialog.amountMinor)
        assertEquals(RatePromptReason.NoOnlineRate, dialog.reason)
        assertTrue(expenses.created.isEmpty())

        viewModel.events.test {
            viewModel.confirmManualRate("15.62")
            assertIs<EditorEvent.Saved>(awaitItem())
        }
        assertNull(viewModel.state.value.dialog)
        assertEquals(Triple("AED", TODAY, "15.62"), currency.manualRates.single())
        assertEquals(ExchangeRate("15.62", RateOrigin.Manual, TODAY), expenses.created.single().rate)
    }

    @Test
    fun `tapping the conversion line offers to override the rate`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.setCurrency(USD)
        viewModel.type("10")
        advanceUntilIdle()

        viewModel.editRate(PHP, lastKnown = null, current = USD_RATE, amountMinor = 1_000)
        advanceUntilIdle()

        val dialog = assertIs<EditorDialog.ManualRate>(viewModel.state.value.dialog)
        assertEquals(RatePromptReason.Override, dialog.reason)
        assertEquals("63.813", dialog.initial)

        viewModel.confirmManualRate("64")
        advanceUntilIdle()

        assertEquals(Conversion("₱640.00", "64", missing = false), viewModel.state.value.conversion)
        assertTrue(expenses.created.isEmpty())
    }

    @Test
    fun `cancelling the rate prompt does not save`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(AED)
        viewModel.type("150")
        viewModel.save()
        advanceUntilIdle()
        viewModel.dismissDialog()
        viewModel.confirmManualRate("15.62")
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertTrue(expenses.created.isEmpty())
    }

    @Test
    fun `an invalid manual rate keeps the prompt open`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(AED)
        viewModel.type("150")
        viewModel.save()
        advanceUntilIdle()
        viewModel.confirmManualRate("abc")
        advanceUntilIdle()

        assertIs<EditorDialog.ManualRate>(viewModel.state.value.dialog)
        assertTrue(expenses.created.isEmpty())
    }

    @Test
    fun `expand hands the draft to the full form`() = runTest(dispatcher) {
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()
        viewModel.type("245")
        viewModel.setNote("Taxi")
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.expand()
            val event = assertIs<EditorEvent.OpenForm>(awaitItem())
            assertEquals("245", event.seed.expression)
            assertEquals("Taxi", event.seed.note)
            assertEquals("PHP", event.seed.currencyCode)
            assertEquals(TODAY, event.seed.date)
        }
    }

    @Test
    fun `a seed pre-fills the sheet`() = runTest(dispatcher) {
        val seed =
            ExpenseSeed(
                expression = "86",
                currencyCode = "USD",
                date = TODAY.minusDays(1),
                tagIds = listOf(COFFEE.id),
                note = "Coffee",
            )
        val state = viewModel(seed).loaded()

        val draft = requireNotNull(state.draft)
        assertEquals("86", draft.expression)
        assertEquals(USD, draft.currency)
        assertEquals(DateChoice.Yesterday, state.dateChoice)
        assertEquals(listOf(COFFEE.id), draft.tagIds)
        assertEquals("Coffee", draft.note)
    }

    @Test
    fun `the add sheet currencies from settings come first in the picker`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(addSheetCurrencyCodes = listOf("AED"))
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        assertEquals(listOf(PHP, AED, USD), viewModel.state.value.currencies)
    }

    @Test
    fun `a provisional rate marks the conversion as pending`() = runTest(dispatcher) {
        currency =
            FakeCurrencyRepository(
                rates = mapOf("USD" to RateResolution.Resolved(USD_RATE.copy(source = RateOrigin.EcbProvisional))),
            )
        val viewModel = viewModel()
        collecting(viewModel)
        advanceUntilIdle()

        viewModel.setCurrency(USD)
        viewModel.type("2")
        advanceUntilIdle()

        assertEquals(Conversion("₱127.63", "63.813", missing = false, pending = true), viewModel.state.value.conversion)
    }
}
