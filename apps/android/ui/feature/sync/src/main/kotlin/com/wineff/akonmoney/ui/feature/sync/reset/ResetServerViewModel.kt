package com.wineff.akonmoney.ui.feature.sync.reset

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeter
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyFlow
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import com.wineff.akonmoney.ui.feature.sync.common.consume
import com.wineff.akonmoney.ui.feature.sync.common.copyChars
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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class ResetMethod { Passphrase, RecoveryKey }

@Immutable
sealed interface ResetStage {
    data class Form(val busy: Boolean = false, val error: ErrorCode? = null) : ResetStage

    data object Key : ResetStage
}

sealed interface ResetEvent {
    data object Finished : ResetEvent
}

@Immutable
data class ResetState(
    val method: ResetMethod = ResetMethod.Passphrase,
    val stage: ResetStage = ResetStage.Form(),
    val meter: MeterUi = MeterUi(),
    val mismatch: Boolean = false,
    val canReset: Boolean = false,
    val confirmKeep: Boolean = false,
    val key: RecoveryKeyUi? = null,
)

class ResetServerViewModel(
    private val savedState: SavedStateHandle,
    private val sync: SyncRepository,
    background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val credential: TextFieldState = TextFieldState()
    val passphrase: TextFieldState = TextFieldState()
    val confirmation: TextFieldState = TextFieldState()
    private val method: StateFlow<String> = savedState.getStateFlow(METHOD_KEY, ResetMethod.Passphrase.name)
    private val stage = MutableStateFlow<ResetStage>(ResetStage.Form())
    private val confirmKeep = MutableStateFlow(false)
    private val keyFlow = RecoveryKeyFlow(sync, viewModelScope, ::onKeyConfirmed)
    val accountName: Flow<String?> = sync.status().map { it.accountName }
    private val meterSource =
        PassphraseMeter(passphrase, accountName.map { it.orEmpty() }, sync, background, viewModelScope)
    private val eventChannel = Channel<ResetEvent>(Channel.BUFFERED)

    val events: Flow<ResetEvent> = eventChannel.receiveAsFlow()
    val lastGroup: TextFieldState get() = keyFlow.lastGroup
    val serverAddress: String? get() = sync.serverAddress

    private val typed = snapshotFlow { Triple(credential.text, passphrase.text, confirmation.text) }
    private val form = combine(method, meterSource.meter, typed) { chosen, meter, _ -> methodOf(chosen) to meter }

    val state: StateFlow<ResetState> =
        combine(form, stage, confirmKeep, keyFlow.state) { (chosen, meter), current, keep, key ->
            ResetState(
                method = chosen,
                stage = current,
                meter = meter,
                mismatch = mismatch(),
                canReset = current is ResetStage.Form && !current.busy && ready(),
                confirmKeep = keep,
                key = key,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            ResetState(method = methodOf(method.value)),
        )

    fun setMethod(value: ResetMethod) {
        if ((stage.value as? ResetStage.Form)?.busy == true) return
        credential.wipe()
        savedState[METHOD_KEY] = value.name
        stage.value = ResetStage.Form()
    }

    fun reset() = reset(keepConfirmed = false)

    fun keepPassphrase() {
        confirmKeep.value = false
        reset(keepConfirmed = true)
    }

    fun dismissKeep() {
        confirmKeep.value = false
    }

    fun keyStored() = keyFlow.stored()

    fun showKeyAgain() = keyFlow.showAgain()

    fun confirmKey() = keyFlow.confirm()

    fun askToLeaveKey() = keyFlow.askToLeave()

    fun stayOnKey() = keyFlow.stay()

    fun leaveKey() = keyFlow.abandon { eventChannel.send(ResetEvent.Finished) }

    override fun onCleared() {
        credential.wipe()
        passphrase.wipe()
        confirmation.wipe()
        keyFlow.wipe()
    }

    private fun reset(keepConfirmed: Boolean) {
        val current = stage.value as? ResetStage.Form ?: return
        if (current.busy || !ready()) return
        stage.value = ResetStage.Form(busy = true)
        val chosen = methodOf(method.value)
        viewModelScope.launch {
            try {
                val key =
                    credential.copyChars().consume { secret ->
                        passphrase.copyChars().consume { fresh ->
                            when (chosen) {
                                ResetMethod.Passphrase -> sync.resetServer(secret, fresh, keepConfirmed)
                                ResetMethod.RecoveryKey -> sync.resetServerWithRecoveryKey(secret, fresh)
                            }
                        }
                    }
                credential.wipe()
                passphrase.wipe()
                confirmation.wipe()
                keyFlow.show(key)
                stage.value = ResetStage.Key
            } catch (failure: DomainError) {
                stage.value = ResetStage.Form(error = failure.code)
                confirmKeep.value = failure.code == ErrorCode.SyncResetKeepNeedsConfirmation
            }
        }
    }

    private suspend fun onKeyConfirmed() {
        eventChannel.send(ResetEvent.Finished)
    }

    private fun ready(): Boolean =
        !credential.isEmpty() && meterSource.acceptsCurrent() && confirmation.sameText(passphrase)

    private fun mismatch(): Boolean = !confirmation.isEmpty() &&
        confirmation.text.length >= passphrase.text.length && !confirmation.sameText(passphrase)

    private fun methodOf(name: String): ResetMethod =
        ResetMethod.entries.firstOrNull { it.name == name } ?: ResetMethod.Passphrase

    private companion object {
        const val METHOD_KEY = "sync_reset_method"
    }
}
