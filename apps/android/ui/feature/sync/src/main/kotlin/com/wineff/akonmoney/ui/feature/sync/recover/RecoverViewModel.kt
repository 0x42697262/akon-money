package com.wineff.akonmoney.ui.feature.sync.recover

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeter
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyFlow
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import com.wineff.akonmoney.ui.feature.sync.common.arrival
import com.wineff.akonmoney.ui.feature.sync.common.consume
import com.wineff.akonmoney.ui.feature.sync.common.copyChars
import com.wineff.akonmoney.ui.feature.sync.common.firstSync
import com.wineff.akonmoney.ui.feature.sync.common.isEmpty
import com.wineff.akonmoney.ui.feature.sync.common.sameText
import com.wineff.akonmoney.ui.feature.sync.common.wipe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
sealed interface RecoverStage {
    data class EnterKey(val busy: Boolean = false, val error: ErrorCode? = null) : RecoverStage

    data class NewPassphrase(val error: ErrorCode? = null) : RecoverStage

    data object Working : RecoverStage

    data class AfterRecovery(
        val arrival: Arrival? = null,
        val needsPassphrase: Boolean = false,
        val keyLost: Boolean = false,
        val busy: Boolean = false,
        val error: ErrorCode? = null,
    ) : RecoverStage

    data object Key : RecoverStage

    data class Syncing(val sync: FirstSync) : RecoverStage
}

enum class RecoverDialog { ReplaceData, BecomeAccountData }

enum class AfterRecoveryChoice { RotateKeys, NewRecoveryKey }

sealed interface RecoverEvent {
    data object Finished : RecoverEvent
}

@Immutable
data class RecoverState(
    val accountName: String = "",
    val stage: RecoverStage = RecoverStage.EnterKey(),
    val meter: MeterUi = MeterUi(),
    val mismatch: Boolean = false,
    val canContinue: Boolean = false,
    val canRecover: Boolean = false,
    val dialog: RecoverDialog? = null,
    val key: RecoveryKeyUi? = null,
)

class RecoverViewModel(
    private val savedState: SavedStateHandle,
    private val sync: SyncRepository,
    initialName: String,
    background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val recoveryKey: TextFieldState = TextFieldState()
    val newPassphrase: TextFieldState = TextFieldState()
    val confirmation: TextFieldState = TextFieldState()
    private val name: StateFlow<String> = savedState.getStateFlow(NAME_KEY, initialName)
    private val stage = MutableStateFlow<RecoverStage>(restoredStage())
    private val dialog = MutableStateFlow<RecoverDialog?>(null)
    private var pendingConfirmations = SignInConfirmations()
    private val keyFlow = RecoveryKeyFlow(sync, viewModelScope, ::onKeyConfirmed)
    private val meterSource = PassphraseMeter(newPassphrase, name, sync, background, viewModelScope)
    private val eventChannel = Channel<RecoverEvent>(Channel.BUFFERED)

    val events: Flow<RecoverEvent> = eventChannel.receiveAsFlow()
    val lastGroup: TextFieldState get() = keyFlow.lastGroup
    val serverAddress: String? get() = sync.serverAddress

    private val fields =
        combine(
            name,
            meterSource.meter,
            snapshotFlow { Triple(recoveryKey.text, newPassphrase.text, confirmation.text) },
        ) { account, meter, _ -> Triple(account, meter, mismatch()) }

    val state: StateFlow<RecoverState> =
        combine(fields, stage, dialog, keyFlow.state) { (account, meter, mismatch), current, shown, key ->
            RecoverState(
                accountName = account,
                stage = current,
                meter = meter,
                mismatch = mismatch,
                canContinue = current is RecoverStage.EnterKey && !current.busy && account.isNotBlank() &&
                    !recoveryKey.isEmpty(),
                canRecover = current is RecoverStage.NewPassphrase && meterSource.acceptsCurrent() &&
                    confirmation.sameText(newPassphrase),
                dialog = shown,
                key = key,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            RecoverState(accountName = name.value, stage = stage.value),
        )

    init {
        (stage.value as? RecoverStage.Syncing)?.let { runFirstSync(it.sync.direction, it.sync.arrival) }
    }

    fun onNameChange(value: String) {
        savedState[NAME_KEY] = value
    }

    fun checkKey() {
        val current = stage.value as? RecoverStage.EnterKey ?: return
        if (current.busy || name.value.isBlank() || recoveryKey.isEmpty()) return
        stage.value = RecoverStage.EnterKey(busy = true)
        viewModelScope.launch {
            stage.value =
                try {
                    recoveryKey.copyChars().consume { chars -> sync.checkRecoveryKey(chars) }
                    RecoverStage.NewPassphrase()
                } catch (failure: DomainError) {
                    RecoverStage.EnterKey(error = failure.code)
                }
        }
    }

    fun backToKey() {
        if (stage.value is RecoverStage.NewPassphrase) stage.value = RecoverStage.EnterKey()
    }

    fun recover() = recover(SignInConfirmations())

    fun confirmReplace() {
        if (dialog.value != RecoverDialog.ReplaceData) return
        val confirmed = pendingConfirmations.copy(replaceLocalData = true)
        dismissDialog()
        recover(confirmed)
    }

    fun confirmBecomeAccountData() {
        if (dialog.value != RecoverDialog.BecomeAccountData) return
        val confirmed = pendingConfirmations.copy(becomeAccountData = true)
        dismissDialog()
        recover(confirmed)
    }

    fun dismissDialog() {
        pendingConfirmations = SignInConfirmations()
        dialog.value = null
    }

    fun choose(choice: AfterRecoveryChoice) {
        val current = stage.value as? RecoverStage.AfterRecovery ?: return
        if (current.busy || newPassphrase.isEmpty()) return
        stage.value = current.copy(busy = true, error = null)
        viewModelScope.launch {
            try {
                val key =
                    newPassphrase.copyChars().consume { chars ->
                        when (choice) {
                            AfterRecoveryChoice.RotateKeys -> sync.rotateKeys(chars)
                            AfterRecoveryChoice.NewRecoveryKey -> sync.replaceRecoveryKey(chars)
                        }
                    }
                showKey(key)
            } catch (failure: DomainError) {
                stage.value = current.copy(busy = false, error = failure.code)
            }
        }
    }

    private fun showKey(key: CharArray) {
        savedState[KEY_PENDING_KEY] = true
        newPassphrase.wipe()
        keyFlow.show(key)
        stage.value = RecoverStage.Key
    }

    fun keepKey() {
        val current = stage.value as? RecoverStage.AfterRecovery ?: return
        if (current.busy || current.keyLost) return
        newPassphrase.wipe()
        runFirstSync(FirstSyncDirection.Download, Arrival.Recovered(current.arrival))
    }

    fun keyStored() = keyFlow.stored()

    fun showKeyAgain() = keyFlow.showAgain()

    fun confirmKey() = keyFlow.confirm()

    fun askToLeaveKey() = keyFlow.askToLeave()

    fun stayOnKey() = keyFlow.stay()

    fun leaveKey() = keyFlow.abandon { eventChannel.send(RecoverEvent.Finished) }

    fun retrySync() {
        val failed = (stage.value as? RecoverStage.Syncing)?.sync as? FirstSync.Failed ?: return
        runFirstSync(failed.direction, failed.arrival)
    }

    fun finish() {
        viewModelScope.launch { eventChannel.send(RecoverEvent.Finished) }
    }

    override fun onCleared() {
        recoveryKey.wipe()
        newPassphrase.wipe()
        confirmation.wipe()
        keyFlow.wipe()
    }

    private fun recover(confirm: SignInConfirmations) {
        val account = name.value.trim()
        if (stage.value !is RecoverStage.NewPassphrase || !meterSource.acceptsCurrent()) return
        if (!confirmation.sameText(newPassphrase)) return
        stage.value = RecoverStage.Working
        viewModelScope.launch {
            try {
                val result =
                    recoveryKey.copyChars().consume { key ->
                        newPassphrase.copyChars().consume { fresh -> sync.recover(account, key, fresh, confirm) }
                    }
                recoveryKey.wipe()
                confirmation.wipe()
                onRecovered(result)
            } catch (failure: DomainError) {
                onRecoverFailed(failure.code, confirm)
            }
        }
    }

    private fun onRecovered(result: SignInResult) {
        savedState[RECOVERED_KEY] = true
        val arrival = result.arrival()
        savedState[RESULT_KEY] = arrival
        if (result is SignInResult.CompletedEmptyAccount) {
            showKey(result.recoveryKey)
        } else {
            stage.value = RecoverStage.AfterRecovery(arrival)
        }
    }

    private fun onRecoverFailed(code: ErrorCode, confirm: SignInConfirmations) {
        stage.value =
            when (code) {
                ErrorCode.SyncRecoveryFailed, ErrorCode.SyncRecoveryKeyTypo -> RecoverStage.EnterKey(error = code)
                else -> RecoverStage.NewPassphrase(error = code)
            }
        dialog.value =
            when (code) {
                ErrorCode.SyncSignInReplacesData -> RecoverDialog.ReplaceData
                ErrorCode.SyncAccountEmpty -> RecoverDialog.BecomeAccountData
                else -> null
            }
        if (dialog.value != null) pendingConfirmations = confirm
    }

    private suspend fun onKeyConfirmed() {
        savedState[KEY_PENDING_KEY] = false
        val result = savedState.get<Arrival>(RESULT_KEY)
        val direction =
            if (result == Arrival.CompletedEmptyAccount) FirstSyncDirection.Upload else FirstSyncDirection.Download
        runFirstSync(direction, Arrival.Recovered(result))
    }

    private fun runFirstSync(direction: FirstSyncDirection, arrival: Arrival) {
        savedState[ARRIVAL_KEY] = arrival
        savedState[DIRECTION_KEY] = direction.name
        val running = FirstSync.Running(direction, arrival)
        stage.value = RecoverStage.Syncing(running)
        viewModelScope.launch { stage.value = RecoverStage.Syncing(sync.firstSync(running)) }
    }

    private fun restoredStage(): RecoverStage {
        val arrival = savedState.get<Arrival>(ARRIVAL_KEY)
        val direction = FirstSyncDirection.entries.firstOrNull { it.name == savedState.get<String>(DIRECTION_KEY) }
        return when {
            arrival != null ->
                RecoverStage.Syncing(FirstSync.Running(direction ?: FirstSyncDirection.Download, arrival))

            savedState.get<Boolean>(RECOVERED_KEY) == true ->
                RecoverStage.AfterRecovery(
                    arrival = savedState.get<Arrival>(RESULT_KEY),
                    needsPassphrase = true,
                    keyLost = savedState.get<Boolean>(KEY_PENDING_KEY) == true,
                )

            else -> RecoverStage.EnterKey()
        }
    }

    private fun mismatch(): Boolean = !confirmation.isEmpty() &&
        confirmation.text.length >= newPassphrase.text.length && !confirmation.sameText(newPassphrase)

    private companion object {
        const val NAME_KEY = "sync_recover_name"
        const val KEY_PENDING_KEY = "sync_recover_key_pending"
        const val RECOVERED_KEY = "sync_recover_recovered"
        const val ARRIVAL_KEY = "sync_recover_arrival"
        const val DIRECTION_KEY = "sync_recover_direction"
        const val RESULT_KEY = "sync_recover_result"
    }
}
