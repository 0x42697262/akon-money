package com.wineff.akonmoney.ui.feature.settings.currency

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.settings.SettingsConstants
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

enum class MissingReason { ManualOnly, OnlineOff, Unavailable }

data class MissingRate(val currencyCode: String, val days: Int, val firstDate: LocalDate, val reason: MissingReason)

sealed interface CurrencyDialog {
    data object MainPicker : CurrencyDialog

    data class AddSheetPicker(val selected: List<String>) : CurrencyDialog

    data class ConfirmSwitch(val target: Currency) : CurrencyDialog

    data class Switching(val target: Currency, val done: Int, val total: Int) : CurrencyDialog {
        val cancellable: Boolean get() = total == 0 || done < total
    }

    data class MissingRates(val target: Currency, val missing: List<MissingRate>) : CurrencyDialog

    data class Failed(val target: Currency, val code: ErrorCode) : CurrencyDialog
}

sealed interface CurrencyEvent {
    data class Switched(val currency: Currency, val updated: Int) : CurrencyEvent

    data class SaveFailed(val code: ErrorCode) : CurrencyEvent
}

@Immutable
data class CurrencySettingsState(
    val load: LoadState = LoadState.Loading,
    val main: Currency? = null,
    val currencies: List<Currency> = emptyList(),
    val onlineRates: Boolean = true,
    val addSheetCodes: List<String> = emptyList(),
    val savedRates: List<SavedRate> = emptyList(),
    val expenseCount: Long = 0,
    val dialog: CurrencyDialog? = null,
)

class CurrencySettingsViewModel(
    private val savedState: SavedStateHandle,
    private val currency: CurrencyRepository,
    private val preferences: PreferencesRepository,
    backup: BackupRepository,
) : ViewModel() {
    private val dialog =
        MutableStateFlow<CurrencyDialog?>(
            savedState.get<ArrayList<String>>(SettingsConstants.ADD_SHEET_STATE_KEY)?.let {
                CurrencyDialog.AddSheetPicker(it.toList())
            },
        )
    private val eventChannel = Channel<CurrencyEvent>(Channel.BUFFERED)
    private var switchJob: Job? = null
    private val loadRetry = LoadRetry()

    val events: Flow<CurrencyEvent> = eventChannel.receiveAsFlow()

    private val all = flow { emit(currency.currencies()) }
    private val currencies =
        combine(currency.mainCurrency(), all) { main, list ->
            main to
                listOf(main) + list.filterNot { it.code == main.code }
        }

    val state: StateFlow<CurrencySettingsState> =
        combine(
            currencies,
            preferences.preferences(),
            currency.savedRates(),
            backup.stats().map { it.expenseCount },
            dialog,
        ) { (main, list), prefs, saved, count, open ->
            CurrencySettingsState(
                load = LoadState.Content,
                main = main,
                currencies = list,
                onlineRates = prefs.onlineRates,
                addSheetCodes = prefs.addSheetCurrencies(main.code),
                savedRates = saved,
                expenseCount = count,
                dialog = open,
            )
        }.recoverLoad(loadRetry) { CurrencySettingsState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(SettingsConstants.STOP_TIMEOUT_MILLIS),
                CurrencySettingsState(),
            )

    init {
        viewModelScope.launch {
            dialog.collect { open ->
                savedState[SettingsConstants.ADD_SHEET_STATE_KEY] =
                    (open as? CurrencyDialog.AddSheetPicker)?.selected?.let(::ArrayList)
            }
        }
    }

    fun retry() = loadRetry.retry()

    private fun saving(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(CurrencyEvent.SaveFailed(error.code))
            }
        }
    }

    fun openMainPicker() {
        dialog.value = CurrencyDialog.MainPicker
    }

    fun pickMain(target: Currency) {
        dialog.value = if (target.code == state.value.main?.code) null else CurrencyDialog.ConfirmSwitch(target)
    }

    fun confirmSwitch() {
        val target = (dialog.value as? CurrencyDialog.ConfirmSwitch)?.target ?: return
        dialog.value = CurrencyDialog.Switching(target, done = 0, total = 0)
        switchJob?.cancel()
        switchJob =
            viewModelScope.launch {
                try {
                    currency.changeMainCurrency(target.code).collect { step -> onStep(target, step) }
                } catch (error: DomainError) {
                    dialog.value = CurrencyDialog.Failed(target, error.code)
                }
            }
    }

    fun cancelSwitch() {
        val current = dialog.value as? CurrencyDialog.Switching
        if (current != null && !current.cancellable) return
        switchJob?.cancel()
        switchJob = null
        dialog.value = null
    }

    fun dismiss() {
        if (dialog.value is CurrencyDialog.Switching) return
        dialog.value = null
    }

    fun setOnlineRates(enabled: Boolean) {
        saving { preferences.setOnlineRates(enabled) }
    }

    fun openAddSheetPicker() {
        dialog.value = CurrencyDialog.AddSheetPicker(state.value.addSheetCodes)
    }

    fun toggleAddSheet(code: String) {
        if (code == state.value.main?.code) return
        dialog.update { open ->
            if (open !is CurrencyDialog.AddSheetPicker) return@update open
            open.copy(selected = if (code in open.selected) open.selected - code else open.selected + code)
        }
    }

    fun saveAddSheet() {
        val picked = (dialog.value as? CurrencyDialog.AddSheetPicker)?.selected ?: return
        val ordered = state.value.currencies.map { it.code }.filter { it in picked }
        dialog.value = null
        saving { preferences.setAddSheetCurrencies(ordered) }
    }

    private suspend fun onStep(target: Currency, step: MainCurrencyChange) {
        when (step) {
            is MainCurrencyChange.Resolving ->
                dialog.value = CurrencyDialog.Switching(target, step.done, step.total)

            is MainCurrencyChange.NeedsManualRates ->
                dialog.value = CurrencyDialog.MissingRates(target, missingRates(step.missing, target))

            is MainCurrencyChange.Done -> {
                dialog.value = null
                eventChannel.send(CurrencyEvent.Switched(step.currency, step.updated))
            }
        }
    }

    private suspend fun missingRates(needs: List<RateNeed>, target: Currency): List<MissingRate> {
        val online = preferences.preferences().first().onlineRates
        val byCode = state.value.currencies.associateBy { it.code }
        return needs.groupBy { it.currencyCode }.map { (code, list) ->
            MissingRate(
                currencyCode = code,
                days = list.map { it.date }.distinct().size,
                firstDate = list.minOf { it.date },
                reason = reasonFor(byCode[code], target, online),
            )
        }
    }

    private fun reasonFor(from: Currency?, target: Currency, online: Boolean): MissingReason = when {
        !online -> MissingReason.OnlineOff
        from?.onlineRates != true || !target.onlineRates -> MissingReason.ManualOnly
        else -> MissingReason.Unavailable
    }
}
