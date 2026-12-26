package com.wineff.akonmoney.ui.feature.sync.signin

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
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyFlow
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import com.wineff.akonmoney.ui.feature.sync.common.arrival
import com.wineff.akonmoney.ui.feature.sync.common.consume
import com.wineff.akonmoney.ui.feature.sync.common.copyChars
import com.wineff.akonmoney.ui.feature.sync.common.firstSync
import com.wineff.akonmoney.ui.feature.sync.common.isEmpty
import com.wineff.akonmoney.ui.feature.sync.common.wipe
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
sealed interface SignInStage {
    data class Form(val busy: Boolean = false, val error: ErrorCode? = null) : SignInStage

    data object Downloading : SignInStage

    data object Key : SignInStage

    data class KeyLost(val busy: Boolean = false, val error: ErrorCode? = null) : SignInStage

    data class Syncing(val sync: FirstSync) : SignInStage
}

enum class SignInDialog { ReplaceData, BecomeAccountData }

sealed interface SignInEvent {
    data object Finished : SignInEvent
}

@Immutable
data class SignInState(
    val accountName: String = "",
    val stage: SignInStage = SignInStage.Form(),
    val dialog: SignInDialog? = null,
    val key: RecoveryKeyUi? = null,
    val canSignIn: Boolean = false,
) {
    val recoveryHint: Boolean
        get() = (stage as? SignInStage.Form)?.error == ErrorCode.SyncLoginFailed
}

class SignInViewModel(private val savedState: SavedStateHandle, private val sync: SyncRepository, initialName: String) :
    ViewModel() {
    val passphrase: TextFieldState = TextFieldState()
    private val name: StateFlow<String> = savedState.getStateFlow(NAME_KEY, initialName)
    private val stage = MutableStateFlow<SignInStage>(restoredStage())
    private val dialog = MutableStateFlow<SignInDialog?>(null)
    private val keyFlow = RecoveryKeyFlow(sync, viewModelScope, ::onKeyConfirmed)
    private val eventChannel = Channel<SignInEvent>(Channel.BUFFERED)

    val events: Flow<SignInEvent> = eventChannel.receiveAsFlow()
    val lastGroup: TextFieldState get() = keyFlow.lastGroup
    val serverAddress: String? get() = sync.serverAddress

    val state: StateFlow<SignInState> =
        combine(name, stage, dialog, keyFlow.state, snapshotFlow { passphrase.text.isEmpty() }) {
                account,
                current,
                shown,
                key,
                empty,
            ->
            SignInState(
                accountName = account,
                stage = current,
                dialog = shown,
                key = key,
                canSignIn = current is SignInStage.Form && !current.busy && account.isNotBlank() && !empty,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            SignInState(accountName = name.value, stage = stage.value),
        )

    init {
        (stage.value as? SignInStage.Syncing)?.let { runFirstSync(it.sync.direction, it.sync.arrival) }
    }

    fun onNameChange(value: String) {
        savedState[NAME_KEY] = value
    }

    fun signIn() = signIn(SignInConfirmations())

    fun confirmReplace() {
        dialog.value = null
        signIn(SignInConfirmations(replaceLocalData = true))
    }

    fun confirmBecomeAccountData() {
        dialog.value = null
        signIn(SignInConfirmations(becomeAccountData = true))
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun makeNewKey() {
        val current = stage.value as? SignInStage.KeyLost ?: return
        if (current.busy || passphrase.isEmpty()) return
        stage.value = SignInStage.KeyLost(busy = true)
        viewModelScope.launch {
            try {
                val key = passphrase.copyChars().consume { chars -> sync.replaceRecoveryKey(chars) }
                passphrase.wipe()
                keyFlow.show(key)
                stage.value = SignInStage.Key
            } catch (failure: DomainError) {
                stage.value = SignInStage.KeyLost(error = failure.code)
            }
        }
    }

    fun keyStored() = keyFlow.stored()

    fun showKeyAgain() = keyFlow.showAgain()

    fun confirmKey() = keyFlow.confirm()

    fun askToLeaveKey() = keyFlow.askToLeave()

    fun stayOnKey() = keyFlow.stay()

    fun leaveKey() = keyFlow.abandon { eventChannel.send(SignInEvent.Finished) }

    fun retrySync() {
        val failed = (stage.value as? SignInStage.Syncing)?.sync as? FirstSync.Failed ?: return
        runFirstSync(failed.direction, failed.arrival)
    }

    fun finish() {
        viewModelScope.launch { eventChannel.send(SignInEvent.Finished) }
    }

    override fun onCleared() {
        passphrase.wipe()
        keyFlow.wipe()
    }

    private fun signIn(confirm: SignInConfirmations) {
        val account = name.value.trim()
        val current = stage.value as? SignInStage.Form ?: return
        if (current.busy || account.isEmpty() || passphrase.isEmpty()) return
        stage.value = SignInStage.Downloading
        viewModelScope.launch {
            try {
                val result = passphrase.copyChars().consume { chars -> sync.signIn(account, chars, confirm) }
                onSignedIn(result)
            } catch (failure: DomainError) {
                stage.value = SignInStage.Form(error = failure.code)
                dialog.value =
                    when (failure.code) {
                        ErrorCode.SyncSignInReplacesData -> SignInDialog.ReplaceData
                        ErrorCode.SyncAccountEmpty -> SignInDialog.BecomeAccountData
                        else -> null
                    }
            }
        }
    }

    private fun onSignedIn(result: SignInResult) {
        if (result is SignInResult.CompletedEmptyAccount) {
            savedState[KEY_PENDING_KEY] = true
            keyFlow.show(result.recoveryKey)
            stage.value = SignInStage.Key
            passphrase.wipe()
            return
        }
        passphrase.wipe()
        runFirstSync(FirstSyncDirection.Download, result.arrival())
    }

    private suspend fun onKeyConfirmed() {
        savedState[KEY_PENDING_KEY] = false
        runFirstSync(FirstSyncDirection.Upload, Arrival.CompletedEmptyAccount)
    }

    private fun runFirstSync(direction: FirstSyncDirection, arrival: Arrival) {
        savedState[ARRIVAL_KEY] = arrival
        savedState[DIRECTION_KEY] = direction.name
        val running = FirstSync.Running(direction, arrival)
        stage.value = SignInStage.Syncing(running)
        viewModelScope.launch { stage.value = SignInStage.Syncing(sync.firstSync(running)) }
    }

    private fun restoredStage(): SignInStage {
        val arrival = savedState.get<Arrival>(ARRIVAL_KEY)
        val direction = FirstSyncDirection.entries.firstOrNull { it.name == savedState.get<String>(DIRECTION_KEY) }
        return when {
            savedState.get<Boolean>(KEY_PENDING_KEY) == true -> SignInStage.KeyLost()
            arrival == null -> SignInStage.Form()
            else -> SignInStage.Syncing(FirstSync.Running(direction ?: FirstSyncDirection.Download, arrival))
        }
    }

    private companion object {
        const val NAME_KEY = "sync_sign_in_name"
        const val KEY_PENDING_KEY = "sync_sign_in_key_pending"
        const val ARRIVAL_KEY = "sync_sign_in_arrival"
        const val DIRECTION_KEY = "sync_sign_in_direction"
    }
}
