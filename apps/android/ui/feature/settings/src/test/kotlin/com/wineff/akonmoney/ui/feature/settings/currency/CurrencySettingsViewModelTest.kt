package com.wineff.akonmoney.ui.feature.settings.currency

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.settings.AED
import com.wineff.akonmoney.ui.feature.settings.EUR
import com.wineff.akonmoney.ui.feature.settings.FailureSwitch
import com.wineff.akonmoney.ui.feature.settings.FakeBackup
import com.wineff.akonmoney.ui.feature.settings.FakeCurrencyRepository
import com.wineff.akonmoney.ui.feature.settings.FakePreferencesRepository
import com.wineff.akonmoney.ui.feature.settings.JPY
import com.wineff.akonmoney.ui.feature.settings.PHP
import com.wineff.akonmoney.ui.feature.settings.USD
import com.wineff.akonmoney.ui.feature.settings.afterProcessDeath
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.consumeAsFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.LocalDate
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val NOV_13: LocalDate = LocalDate.parse("2026-11-13")
private val NOV_14: LocalDate = LocalDate.parse("2026-11-14")

private const val SYNTHETIC_WRITE_FAILURE = "synthetic write failure"

private const val UNDATED_EXPENSE_ID = 41L

class CurrencySettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val currency = FakeCurrencyRepository()
    private val preferences = FakePreferencesRepository()
    private val backup = FakeBackup(DbStats(1_000, 2_814, 48, 7))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused online-rates write reports a save failure instead of crashing`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setOnlineRates(enabled: Boolean): Unit =
                    throw DomainError.Storage(SYNTHETIC_WRITE_FAILURE)
            }
        val viewModel = CurrencySettingsViewModel(SavedStateHandle(), currency, refusing, backup)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setOnlineRates(false)
            advanceUntilIdle()
            assertEquals(CurrencyEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
    }

    @Test
    fun `the add sheet currency selection survives process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openAddSheetPicker()
        first.toggleAddSheet("JPY")
        first.toggleAddSheet("USD")
        advanceUntilIdle()

        val restored = started(handle.afterProcessDeath())

        assertEquals(CurrencyDialog.AddSheetPicker(listOf("PHP", "JPY")), restored.state.value.dialog)
        restored.saveAddSheet()
        advanceUntilIdle()
        assertEquals(listOf("PHP", "JPY"), preferences.prefs.value.addSheetCurrencyCodes)
    }

    @Test
    fun `a closed add sheet stays closed after process death`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.openAddSheetPicker()
        first.dismiss()
        advanceUntilIdle()

        assertNull(started(handle.afterProcessDeath()).state.value.dialog)
    }

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : CurrencyRepository by currency {
                override fun savedRates(): Flow<List<SavedRate>> = failure.guard(currency.savedRates())
            }
        val viewModel = CurrencySettingsViewModel(SavedStateHandle(), guarded, preferences, backup)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): CurrencySettingsViewModel {
        val viewModel = CurrencySettingsViewModel(handle, currency, preferences, backup)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the screen lists the main currency first, the default add sheet set and saved rates`() = runTest(dispatcher) {
        val usdRate = SavedRate("USD", "PHP", ExchangeRate("63.813", RateOrigin.Ecb, NOV_13))
        currency.saved.value = listOf(usdRate)
        val state = started().state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(PHP, state.main)
        assertEquals(listOf(PHP, EUR, USD, JPY, AED), state.currencies)
        assertEquals(listOf("PHP", "USD"), state.addSheetCodes)
        assertTrue(state.onlineRates)
        assertEquals(listOf(usdRate), state.savedRates)
        assertEquals(2_814, state.expenseCount)
    }

    @Test
    fun `picking the main currency again closes the picker without asking`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openMainPicker()
        advanceUntilIdle()
        assertEquals(CurrencyDialog.MainPicker, viewModel.state.value.dialog)

        viewModel.pickMain(PHP)
        advanceUntilIdle()

        assertNull(viewModel.state.value.dialog)
        assertTrue(currency.requested.isEmpty())
    }

    @Test
    fun `switching shows live progress and ends with one event`() = runTest(dispatcher) {
        val steps = Channel<MainCurrencyChange>(Channel.UNLIMITED)
        currency.change = { steps.consumeAsFlow() }
        val viewModel = started()
        viewModel.pickMain(USD)
        advanceUntilIdle()
        assertEquals(CurrencyDialog.ConfirmSwitch(USD), viewModel.state.value.dialog)

        viewModel.events.test {
            viewModel.confirmSwitch()
            advanceUntilIdle()
            assertEquals(CurrencyDialog.Switching(USD, done = 0, total = 0), viewModel.state.value.dialog)

            steps.send(MainCurrencyChange.Resolving(412, 664))
            advanceUntilIdle()
            val progress = assertIs<CurrencyDialog.Switching>(viewModel.state.value.dialog)
            assertEquals(412 to 664, progress.done to progress.total)
            assertTrue(progress.cancellable)

            steps.send(MainCurrencyChange.Resolving(664, 664))
            advanceUntilIdle()
            assertFalse(assertIs<CurrencyDialog.Switching>(viewModel.state.value.dialog).cancellable)

            steps.send(MainCurrencyChange.Done(2_814, USD))
            steps.close()
            advanceUntilIdle()
            assertEquals(CurrencyEvent.Switched(USD, 2_814), awaitItem())
            assertNull(viewModel.state.value.dialog)
        }
        assertEquals(listOf("USD"), currency.requested)
    }

    @Test
    fun `cancel stops fetching before anything is written`() = runTest(dispatcher) {
        val steps = Channel<MainCurrencyChange>(Channel.UNLIMITED)
        var cancelled = false
        currency.change = {
            steps.consumeAsFlow().onCompletion { cause -> cancelled = cause is CancellationException }
        }
        val viewModel = started()
        viewModel.pickMain(USD)
        viewModel.confirmSwitch()
        steps.send(MainCurrencyChange.Resolving(3, 10))
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.cancelSwitch()
            advanceUntilIdle()
            assertTrue(steps.trySend(MainCurrencyChange.Done(10, USD)).isFailure)
            advanceUntilIdle()
            expectNoEvents()
        }
        assertTrue(cancelled)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `missing rates name each currency with its reason and change nothing`() = runTest(dispatcher) {
        currency.change = {
            flow {
                emit(
                    MainCurrencyChange.NeedsManualRates(
                        listOf(RateNeed("AED", NOV_13), RateNeed("AED", NOV_14), RateNeed("PHP", NOV_14)),
                    ),
                )
            }
        }
        val viewModel = started()
        viewModel.pickMain(USD)
        viewModel.confirmSwitch()
        advanceUntilIdle()

        val dialog = assertIs<CurrencyDialog.MissingRates>(viewModel.state.value.dialog)
        assertEquals(USD, dialog.target)
        assertEquals(
            listOf(
                MissingRate("AED", days = 2, firstDate = NOV_13, reason = MissingReason.ManualOnly),
                MissingRate("PHP", days = 1, firstDate = NOV_14, reason = MissingReason.Unavailable),
            ),
            dialog.missing,
        )
        assertEquals(PHP, currency.main.value)
    }

    @Test
    fun `with online rates off every missing rate says so`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(onlineRates = false)
        currency.change = { flow { emit(MainCurrencyChange.NeedsManualRates(listOf(RateNeed("PHP", NOV_14)))) } }
        val viewModel = started()
        viewModel.pickMain(USD)
        viewModel.confirmSwitch()
        advanceUntilIdle()

        val dialog = assertIs<CurrencyDialog.MissingRates>(viewModel.state.value.dialog)
        assertEquals(listOf(MissingReason.OnlineOff), dialog.missing.map { it.reason })
    }

    @Test
    fun `a switch refused for rows without a date names that failure`() = runTest(dispatcher) {
        val refusal = ErrorCode.MainCurrencyNeedsDates(UNDATED_EXPENSE_ID)
        currency.change = { flow { throw DomainError.Validation(refusal, "expense needs a date") } }
        val viewModel = started()
        viewModel.pickMain(JPY)
        viewModel.confirmSwitch()
        advanceUntilIdle()

        assertEquals(CurrencyDialog.Failed(JPY, refusal), viewModel.state.value.dialog)
    }

    @Test
    fun `a failed switch shows the error`() = runTest(dispatcher) {
        currency.change = { flow { throw DomainError.Storage("disk full") } }
        val viewModel = started()
        viewModel.pickMain(JPY)
        viewModel.confirmSwitch()
        advanceUntilIdle()

        assertEquals(CurrencyDialog.Failed(JPY, ErrorCode.StorageFailed), viewModel.state.value.dialog)
        viewModel.dismiss()
        advanceUntilIdle()
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `the online rates switch writes the preference`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setOnlineRates(false)
        advanceUntilIdle()
        assertFalse(preferences.prefs.value.onlineRates)
        assertFalse(viewModel.state.value.onlineRates)
    }

    @Test
    fun `the add sheet picker keeps the main currency and saves in list order`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openAddSheetPicker()
        advanceUntilIdle()
        assertEquals(CurrencyDialog.AddSheetPicker(listOf("PHP", "USD")), viewModel.state.value.dialog)

        viewModel.toggleAddSheet("AED")
        viewModel.toggleAddSheet("JPY")
        viewModel.toggleAddSheet("PHP")
        viewModel.toggleAddSheet("USD")
        advanceUntilIdle()
        assertEquals(
            CurrencyDialog.AddSheetPicker(listOf("PHP", "AED", "JPY")),
            viewModel.state.value.dialog,
        )
        viewModel.saveAddSheet()
        advanceUntilIdle()

        assertEquals(listOf("PHP", "JPY", "AED"), preferences.prefs.value.addSheetCurrencyCodes)
        assertEquals(listOf("PHP", "JPY", "AED"), viewModel.state.value.addSheetCodes)
        assertNull(viewModel.state.value.dialog)
    }
}
