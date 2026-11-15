package com.wineff.akonmoney.ui.feature.editor

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.feature.editor.add.AddViewModel
import com.wineff.akonmoney.ui.feature.editor.edit.EditViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.ByteArrayOutputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-14T12:31:00Z"), ZoneOffset.UTC)
private val TODAY = LocalDate.of(2026, 11, 14)
private const val GRAB_ID = 2814L

class DraftRestoreTest {
    private val dispatcher = StandardTestDispatcher()
    private val expenses = FakeExpenseRepository(listOf(expense(GRAB_ID, 24_500, "Grab to office", TRANSPORT)))
    private val currency =
        FakeCurrencyRepository(
            rates = mapOf("AED" to RateResolution.NeedsManualRate(ExchangeRate("15.58", RateOrigin.Manual, TODAY))),
        )

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun add(handle: SavedStateHandle, seed: ExpenseSeed = ExpenseSeed()) =
        AddViewModel(handle, seed, expenses, FakeTagRepository(), currency, FakePreferencesRepository(), CLOCK)

    private fun edit(handle: SavedStateHandle, id: Long? = GRAB_ID, seed: ExpenseSeed? = null) =
        EditViewModel(handle, id, seed, expenses, FakeTagRepository(), currency, FakePreferencesRepository(), CLOCK)

    private fun TestScope.collecting(vararg states: Flow<*>) {
        states.forEach { flow -> backgroundScope.launch { flow.collect {} } }
    }

    @Test
    fun `the add draft survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = add(handle)
        collecting(first.state)
        advanceUntilIdle()
        listOf("1", "2", "0").forEach { first.onKey(KeypadKey.Digit(it.single())) }
        first.setCurrency(USD)
        first.toggleTag(COFFEE.id)
        first.setNote("Beans")
        first.setDate(TODAY.minusDays(2))
        first.setTime(LocalTime.of(9, 15))
        first.openDialog(EditorDialog.TagPicker)
        advanceUntilIdle()

        val second = add(handle.afterProcessDeath())
        collecting(second.state)
        advanceUntilIdle()

        val state = second.state.value
        val draft = requireNotNull(state.draft)
        assertEquals("120", draft.expression)
        assertEquals(USD, draft.currency)
        assertEquals(listOf(COFFEE.id), draft.tagIds)
        assertEquals("Beans", draft.note)
        assertEquals(TODAY.minusDays(2), draft.date)
        assertEquals(LocalTime.of(9, 15), draft.time)
        assertEquals(EditorDialog.TagPicker, state.dialog)
    }

    @Test
    fun `a typed note does not overwrite restored tags after process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = add(handle)
        collecting(first.state)
        advanceUntilIdle()
        first.toggleTag(COFFEE.id)
        advanceUntilIdle()

        val second = add(handle.afterProcessDeath())
        collecting(second.state)
        advanceUntilIdle()
        second.setNote("Grab to office")
        advanceUntilIdle()

        assertEquals(listOf(COFFEE.id), second.state.value.draft?.tagIds)
    }

    @Test
    fun `a manual rate survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = add(handle)
        collecting(first.state)
        advanceUntilIdle()
        first.setCurrency(AED)
        first.editRate(PHP, lastKnown = null, current = null, amountMinor = null)
        first.confirmManualRate("15.62")
        advanceUntilIdle()

        val second = add(handle.afterProcessDeath())
        collecting(second.state)
        advanceUntilIdle()

        val draft = requireNotNull(second.state.value.draft)
        assertEquals(AED, draft.currency)
        assertEquals("15.62", draft.manualRate?.rate)
        assertEquals(RateOrigin.Manual, draft.manualRate?.source)
    }

    @Test
    fun `the edit draft survives process death and stays dirty`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = edit(handle)
        collecting(first.state)
        advanceUntilIdle()
        first.setExpression("300")
        first.setNote("Grab home")
        first.removeTag(TRANSPORT.id)
        first.back()
        advanceUntilIdle()

        val second = edit(handle.afterProcessDeath())
        collecting(second.state)
        advanceUntilIdle()

        val state = second.state.value
        assertEquals("300", state.draft?.expression)
        assertEquals("Grab home", state.draft?.note)
        assertEquals(emptyList(), state.draft?.tagIds)
        assertTrue(state.dirty)
        assertEquals(EditorDialog.Discard, state.dialog)
    }

    @Test
    fun `a new form draft survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = edit(handle, id = null, seed = ExpenseSeed(expression = "50"))
        collecting(first.state)
        advanceUntilIdle()
        first.setExpression("75")
        advanceUntilIdle()

        val second = edit(handle.afterProcessDeath(), id = null, seed = ExpenseSeed(expression = "50"))
        collecting(second.state)
        advanceUntilIdle()

        assertEquals("75", second.state.value.draft?.expression)
    }
}

private fun SavedStateHandle.afterProcessDeath(): SavedStateHandle =
    SavedStateHandle(keys().associateWith { key -> roundTrip(get<Any?>(key)) })

private fun roundTrip(value: Any?): Any? {
    val bytes = ByteArrayOutputStream().also { out -> ObjectOutputStream(out).use { it.writeObject(value) } }
    return ObjectInputStream(bytes.toByteArray().inputStream()).use { it.readObject() }
}
