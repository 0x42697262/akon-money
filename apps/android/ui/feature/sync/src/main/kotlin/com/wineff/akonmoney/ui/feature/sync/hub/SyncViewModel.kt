package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncDevice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyFlow
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import com.wineff.akonmoney.ui.feature.sync.common.consume
import com.wineff.akonmoney.ui.feature.sync.common.copyChars
import com.wineff.akonmoney.ui.feature.sync.common.isEmpty
import com.wineff.akonmoney.ui.feature.sync.common.wipe
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

private class Loaded(val load: LoadState, val status: SyncStatus?, val schedule: SyncSchedule? = null)

private class Overlay(val dialog: SyncDialog?, val error: ErrorCode?, val task: HubTask?)

class SyncViewModel(
    private val savedState: SavedStateHandle,
    private val sync: SyncRepository,
    private val zone: ZoneId,
    private val background: CoroutineDispatcher = Dispatchers.Default,
) : ViewModel() {
    val dialogPassphrase: TextFieldState = TextFieldState()
    val deleteWord: TextFieldState = TextFieldState()
    private val loadRetry = LoadRetry()
    private val dialog: StateFlow<SyncDialog?> = savedState.getStateFlow(DIALOG_KEY, null)
    private val dialogError = MutableStateFlow<ErrorCode?>(null)
    private val task = MutableStateFlow<HubTask?>(null)
    private var syncStarting = false
    private val deviceReloads = MutableStateFlow(0)
    private val keyFlow = RecoveryKeyFlow(sync, viewModelScope, ::onKeyConfirmed)
    private val eventChannel = Channel<HubEvent>(Channel.BUFFERED)

    val events: Flow<HubEvent> = eventChannel.receiveAsFlow()
    val lastGroup: TextFieldState get() = keyFlow.lastGroup
    val serverAddress: String? get() = sync.serverAddress

    private val loaded: Flow<Loaded> =
        combine(sync.status(), sync.schedule()) { status, schedule -> Loaded(LoadState.Content, status, schedule) }
            .recoverLoad(loadRetry) { Loaded(LoadState.Error, null) }

    private val live: Flow<Boolean> =
        loaded.map { it.status?.isLive() == true }.distinctUntilChanged()

    private val devices: Flow<DevicesUi> =
        combine(live, deviceReloads) { isLive, _ -> isLive }
            .mapLatest { isLive -> if (isLive) loadDevices() else DevicesUi.Hidden }
            .onStart { emit(DevicesUi.Loading) }

    private val overlay: Flow<Overlay> =
        combine(dialog, dialogError, task) { shown, error, working -> Overlay(shown, error, working) }

    val state: StateFlow<SyncHubState> =
        combine(loaded, sync.activity(), devices, overlay, keyFlow.state) {
                source,
                activity,
                deviceList,
                layer,
                key,
            ->
            SyncHubState(
                load = source.load,
                status = source.status,
                activity = activity,
                devices = deviceList,
                dialog = layer.dialog,
                dialogError = layer.error,
                task = layer.task,
                key = key,
                rotationOwed = source.status?.rotationOwed == true,
                schedule = source.schedule,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(SyncUiConstants.STOP_TIMEOUT_MILLIS),
            SyncHubState(),
        )

    init {
        viewModelScope.launch { warmMeterWhenSignedOut() }
    }

    fun retry() = loadRetry.retry()

    fun reloadDevices() {
        deviceReloads.value += 1
    }

    fun syncNow() {
        if (syncStarting || state.value.activity is SyncActivity.Running) return
        syncStarting = true
        viewModelScope.launch {
            try {
                val result = sync.syncNow()
                if (result is SyncActivity.Done) {
                    eventChannel.send(HubEvent.Notice(HubNotice.Synced(result.pulled, result.pushed)))
                }
            } catch (failure: DomainError) {
                eventChannel.send(HubEvent.Failed(failure.code))
            } finally {
                syncStarting = false
            }
        }
    }

    fun openRemove(deviceId: String) = open(SyncDialog.RemoveDevice(deviceId))

    fun setRemoveReason(reason: RemoveReason) {
        val current = dialog.value as? SyncDialog.RemoveDevice ?: return
        savedState[DIALOG_KEY] = current.copy(reason = reason)
    }

    fun openReplaceKey() = open(SyncDialog.ReplaceKey)

    fun openRotate() = open(SyncDialog.RotateKeys)

    fun openSignOut() = open(SyncDialog.SignOut(discard = (state.value.status?.unpushed ?: 0) > 0))

    fun openDelete() {
        deleteWord.clearText()
        open(SyncDialog.DeleteAccount)
    }

    fun openPrivacy() = open(SyncDialog.Privacy)

    fun dismissDialog() {
        if (task.value != null) return
        closeDialog()
    }

    fun confirmDialog() {
        when (val shown = dialog.value) {
            is SyncDialog.RemoveDevice -> remove(shown)

            SyncDialog.ReplaceKey -> withPassphrase(HubTask.ReplacingKey) { chars ->
                showKey(sync.replaceRecoveryKey(chars))
            }

            SyncDialog.RotateKeys -> withPassphrase(HubTask.RotatingKeys) { chars -> rotate(chars) }

            is SyncDialog.SignOut -> signOut(shown.discard)

            SyncDialog.DeleteAccount -> deleteAccount()

            SyncDialog.Privacy, null -> closeDialog()
        }
    }

    fun finishSignOut() = signOut(discard = false)

    fun keepDataAfterDeletion() = signOut(discard = true)

    fun keyStored() = keyFlow.stored()

    fun showKeyAgain() = keyFlow.showAgain()

    fun confirmKey() = keyFlow.confirm()

    fun askToLeaveKey() = keyFlow.askToLeave()

    fun stayOnKey() = keyFlow.stay()

    fun leaveKey() = keyFlow.abandon { code -> code?.let { eventChannel.send(HubEvent.Failed(it)) } }

    override fun onCleared() {
        dialogPassphrase.wipe()
        deleteWord.wipe()
        keyFlow.wipe()
    }

    private fun open(shown: SyncDialog) {
        if (task.value != null) return
        dialogPassphrase.wipe()
        dialogError.value = null
        savedState[DIALOG_KEY] = shown
    }

    private fun closeDialog() {
        dialogPassphrase.wipe()
        dialogError.value = null
        savedState[DIALOG_KEY] = null
    }

    private fun remove(shown: SyncDialog.RemoveDevice) {
        val lost = shown.reason == RemoveReason.LostOrStolen
        withPassphrase(HubTask.RemovingDevice) { chars ->
            val owedNow = lost && sync.markRotationOwed()
            try {
                sync.revokeDevice(chars, shown.deviceId)
            } catch (failure: DomainError) {
                if (owedNow && failure.code.failsBeforeRevoke()) sync.clearRotationOwed()
                throw failure
            }
            reloadDevices()
            eventChannel.send(HubEvent.Notice(HubNotice.DeviceRemoved))
            if (lost) {
                savedState[DIALOG_KEY] = SyncDialog.RotateKeys
                task.value = HubTask.RotatingKeys
                rotate(chars)
            }
        }
    }

    private fun ErrorCode.failsBeforeRevoke(): Boolean =
        this == ErrorCode.SyncLoginFailed || this == ErrorCode.SyncReauthRequired

    private suspend fun rotate(chars: CharArray) {
        val key = sync.rotateKeys(chars)
        reloadDevices()
        showKey(key)
    }

    private fun showKey(key: CharArray) {
        keyFlow.show(key)
    }

    private fun withPassphrase(kind: HubTask, block: suspend (CharArray) -> Unit) {
        if (task.value != null || dialogPassphrase.isEmpty()) return
        task.value = kind
        dialogError.value = null
        viewModelScope.launch {
            try {
                dialogPassphrase.copyChars().consume { chars -> block(chars) }
                closeDialog()
            } catch (failure: DomainError) {
                dialogError.value = failure.code
            } finally {
                task.value = null
            }
        }
    }

    private fun signOut(discard: Boolean) {
        if (task.value != null) return
        task.value = HubTask.SigningOut
        dialogError.value = null
        viewModelScope.launch {
            try {
                sync.signOut(discard)
                closeDialog()
                eventChannel.send(HubEvent.Notice(HubNotice.SignedOut))
            } catch (failure: DomainError) {
                dialogError.value = failure.code
                savedState[DIALOG_KEY] = SyncDialog.SignOut(discard = true)
            } finally {
                task.value = null
            }
        }
    }

    private fun deleteAccount() {
        if (!deleteConfirmed(deleteWord.text)) return
        withPassphrase(HubTask.DeletingAccount) { chars ->
            sync.deleteAccount(chars)
            deleteWord.clearText()
            eventChannel.send(HubEvent.Notice(HubNotice.AccountDeleted))
        }
    }

    private suspend fun onKeyConfirmed() {
        eventChannel.send(HubEvent.Notice(HubNotice.KeyConfirmed))
    }

    private suspend fun loadDevices(): DevicesUi = try {
        DevicesUi.Loaded(sync.devices().map { it.toRow() }.sortedWith(DEVICE_ORDER))
    } catch (failure: DomainError) {
        DevicesUi.Failed(failure.code)
    }

    private suspend fun warmMeterWhenSignedOut() {
        loaded.firstOrNull { it.status?.state == SyncState.SignedOut } ?: return
        try {
            withContext(background) { sync.assessPassphrase(CharArray(0), "") }
        } catch (failure: DomainError) {
            eventChannel.send(HubEvent.Failed(failure.code))
        }
    }

    private fun SyncDevice.toRow(): DeviceRow = DeviceRow(
        id = id,
        current = current,
        added = Instant.ofEpochMilli(createdAtMillis).atZone(zone).toLocalDate(),
        lastSeen = lastSeenAtMillis?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() },
    )

    private companion object {
        const val DIALOG_KEY = "sync_hub_dialog"
        val DEVICE_ORDER: Comparator<DeviceRow> =
            compareByDescending<DeviceRow> { it.current }.thenByDescending { it.lastSeen }.thenByDescending { it.added }
    }
}

private fun SyncStatus.isLive(): Boolean =
    (state == SyncState.SignedIn || state == SyncState.Resuming) && stoppedBy == null
