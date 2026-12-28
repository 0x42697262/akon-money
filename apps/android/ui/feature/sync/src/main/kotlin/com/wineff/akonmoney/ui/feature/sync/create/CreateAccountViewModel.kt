package com.wineff.akonmoney.ui.feature.sync.create

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeter
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyFlow
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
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
sealed interface CreateStage {
    data class Form(val busy: Boolean = false, val error: ErrorCode? = null) : CreateStage

    data object Key : CreateStage

    data class KeyLost(val busy: Boolean = false, val error: ErrorCode? = null) : CreateStage

    data class Syncing(val sync: FirstSync) : CreateStage
}

@Immutable
data class OversizedDialog(
    val values: List<OversizedValue>,
    val removing: String? = null,
    val error: ErrorCode? = null,
    val confirming: String? = null,
)

sealed interface CreateEvent {
    data object Finished : CreateEvent

    data class SettingRemoved(val backupFileName: String) : CreateEvent
}

@Immutable
data class CreateState(
    val accountName: String = "",
    val stage: CreateStage = CreateStage.Form(),
    val meter: MeterUi = MeterUi(),
    val mismatch: Boolean = false,
    val canCreate: Boolean = false,
    val key: RecoveryKeyUi? = null,
    val oversized: OversizedDialog? = null,
)

class CreateAccountViewModel(
    private val savedState: SavedStateHandle,
    private val sync: SyncRepository,
    background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val passphrase: TextFieldState = TextFieldState()
    val confirmation: TextFieldState = TextFieldState()
    val invite: TextFieldState = TextFieldState()
    private val name: StateFlow<String> = savedState.getStateFlow(NAME_KEY, "")
    private val stage = MutableStateFlow<CreateStage>(restoredStage())
    private val oversized = MutableStateFlow<OversizedDialog?>(null)
    private val keyFlow = RecoveryKeyFlow(sync, viewModelScope, ::onKeyConfirmed)
    private val meterSource = PassphraseMeter(passphrase, name, sync, background, viewModelScope)
    private val eventChannel = Channel<CreateEvent>(Channel.BUFFERED)

    val events: Flow<CreateEvent> = eventChannel.receiveAsFlow()
    val lastGroup: TextFieldState get() = keyFlow.lastGroup
    val serverAddress: String? get() = sync.serverAddress

    private val form =
        combine(name, meterSource.meter, snapshotFlow { passphrase.text to confirmation.text }) { account, meter, _ ->
            Triple(account, meter, mismatch())
        }

    val state: StateFlow<CreateState> =
        combine(form, stage, keyFlow.state, oversized) { (account, meter, mismatch), current, key, dialog ->
            CreateState(
                accountName = account,
                stage = current,
                meter = meter,
                mismatch = mismatch,
                canCreate = canCreate(account, current),
                key = key,
                oversized = dialog,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            CreateState(accountName = name.value, stage = stage.value),
        )

    init {
        if (stage.value is CreateStage.Syncing) runFirstSync()
    }

    fun onNameChange(value: String) {
        savedState[NAME_KEY] = value
        if ((stage.value as? CreateStage.Form)?.error != null) stage.value = CreateStage.Form()
    }

    fun create() {
        val account = name.value.trim()
        if (!canCreate(account, stage.value)) return
        stage.value = CreateStage.Form(busy = true)
        viewModelScope.launch {
            try {
                val signed =
                    invite.copyChars().consume { code ->
                        passphrase.copyChars().consume { chars -> sync.signUp(account, code, chars) }
                    }
                savedState[CREATED_KEY] = true
                passphrase.wipe()
                confirmation.wipe()
                invite.wipe()
                keyFlow.show(signed.recoveryKey)
                stage.value = CreateStage.Key
            } catch (failure: DomainError) {
                onCreateFailed(failure.code)
            }
        }
    }

    fun makeNewKey() {
        val current = stage.value as? CreateStage.KeyLost ?: return
        if (current.busy || passphrase.isEmpty()) return
        stage.value = CreateStage.KeyLost(busy = true)
        viewModelScope.launch {
            try {
                val key = passphrase.copyChars().consume { chars -> sync.replaceRecoveryKey(chars) }
                passphrase.wipe()
                keyFlow.show(key)
                stage.value = CreateStage.Key
            } catch (failure: DomainError) {
                stage.value = CreateStage.KeyLost(error = failure.code)
            }
        }
    }

    fun keyStored() = keyFlow.stored()

    fun showKeyAgain() = keyFlow.showAgain()

    fun confirmKey() = keyFlow.confirm()

    fun askToLeaveKey() = keyFlow.askToLeave()

    fun stayOnKey() = keyFlow.stay()

    fun leaveKey() = keyFlow.abandon { eventChannel.send(CreateEvent.Finished) }

    fun retrySync() {
        if ((stage.value as? CreateStage.Syncing)?.sync is FirstSync.Failed) runFirstSync()
    }

    fun finish() {
        viewModelScope.launch { eventChannel.send(CreateEvent.Finished) }
    }

    fun askRemoveSetting(key: String) {
        val dialog = oversized.value ?: return
        if (dialog.values.none { it.settingKey == key && it.removable }) return
        oversized.value = dialog.copy(confirming = key, error = null)
    }

    fun cancelRemoveSetting() {
        oversized.value = oversized.value?.copy(confirming = null)
    }

    fun removeSetting(key: String) {
        val dialog = oversized.value ?: return
        if (dialog.removing != null || dialog.confirming != key) return
        oversized.value = dialog.copy(removing = key, error = null, confirming = null)
        viewModelScope.launch {
            try {
                val backup = sync.removeSettingWithBackup(key)
                val left = sync.oversizedValues()
                oversized.value = left.takeIf { it.isNotEmpty() }?.let { OversizedDialog(it) }
                eventChannel.send(CreateEvent.SettingRemoved(backup))
            } catch (failure: DomainError) {
                oversized.value = dialog.copy(removing = null, error = failure.code)
            }
        }
    }

    fun dismissOversized() {
        oversized.value = null
    }

    override fun onCleared() {
        passphrase.wipe()
        confirmation.wipe()
        invite.wipe()
        keyFlow.wipe()
    }

    private suspend fun onCreateFailed(code: ErrorCode) {
        stage.value = CreateStage.Form(error = code)
        if (code is ErrorCode.SyncValueTooLarge) {
            oversized.value =
                try {
                    OversizedDialog(sync.oversizedValues())
                } catch (failure: DomainError) {
                    OversizedDialog(emptyList(), error = failure.code)
                }
        }
    }

    private suspend fun onKeyConfirmed() {
        savedState[KEY_CONFIRMED_KEY] = true
        runFirstSync()
    }

    private fun runFirstSync() {
        val running = FirstSync.Running(FirstSyncDirection.Upload, Arrival.Created)
        stage.value = CreateStage.Syncing(running)
        viewModelScope.launch { stage.value = CreateStage.Syncing(sync.firstSync(running)) }
    }

    private fun restoredStage(): CreateStage = when {
        savedState.get<Boolean>(CREATED_KEY) != true -> CreateStage.Form()

        savedState.get<Boolean>(KEY_CONFIRMED_KEY) == true ->
            CreateStage.Syncing(FirstSync.Running(FirstSyncDirection.Upload, Arrival.Created))

        else -> CreateStage.KeyLost()
    }

    private fun mismatch(): Boolean = !confirmation.isEmpty() && confirmation.text.length >= passphrase.text.length &&
        !confirmation.sameText(passphrase)

    private fun canCreate(account: String, current: CreateStage): Boolean =
        current is CreateStage.Form && !current.busy && current.error != ErrorCode.SyncAlreadyRegistered &&
            account.isNotBlank() && meterSource.acceptsCurrent() && confirmation.sameText(passphrase)

    private companion object {
        const val NAME_KEY = "sync_create_name"
        const val CREATED_KEY = "sync_create_created"
        const val KEY_CONFIRMED_KEY = "sync_create_key_confirmed"
    }
}
