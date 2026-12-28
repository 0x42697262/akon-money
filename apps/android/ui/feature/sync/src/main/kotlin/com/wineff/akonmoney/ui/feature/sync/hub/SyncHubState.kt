package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants
import java.io.Serializable
import java.time.LocalDate

@Immutable
data class DeviceRow(val id: String, val current: Boolean, val added: LocalDate, val lastSeen: LocalDate?)

@Immutable
sealed interface DevicesUi {
    data object Loading : DevicesUi

    data object Hidden : DevicesUi

    data class Loaded(val rows: List<DeviceRow>) : DevicesUi

    data class Failed(val code: ErrorCode) : DevicesUi
}

enum class RemoveReason { NoLongerUsed, LostOrStolen }

sealed interface SyncDialog : Serializable {
    data class RemoveDevice(val deviceId: String, val reason: RemoveReason = RemoveReason.NoLongerUsed) : SyncDialog

    data object ReplaceKey : SyncDialog

    data object RotateKeys : SyncDialog

    data class SignOut(val discard: Boolean) : SyncDialog

    data object DeleteAccount : SyncDialog

    data object Privacy : SyncDialog
}

enum class HubTask { RemovingDevice, RotatingKeys, ReplacingKey, SigningOut, DeletingAccount }

enum class HubPage {
    Loading,
    Error,
    NotConfigured,
    SignedOut,
    IdentityUnknown,
    SignOutUnfinished,
    AccountDeleted,
    Account,
}

enum class StopKind { SignInAgain, Rollback, Tampered, Other }

sealed interface HubNotice {
    data class Synced(val pulled: Long, val pushed: Long) : HubNotice

    data object DeviceRemoved : HubNotice

    data object KeyConfirmed : HubNotice

    data object SignedOut : HubNotice

    data object AccountDeleted : HubNotice
}

sealed interface HubEvent {
    data class Notice(val notice: HubNotice) : HubEvent

    data class Failed(val code: ErrorCode) : HubEvent
}

@Immutable
data class SyncHubState(
    val load: LoadState = LoadState.Loading,
    val status: SyncStatus? = null,
    val activity: SyncActivity = SyncActivity.Idle,
    val devices: DevicesUi = DevicesUi.Loading,
    val dialog: SyncDialog? = null,
    val dialogError: ErrorCode? = null,
    val task: HubTask? = null,
    val key: RecoveryKeyUi? = null,
    val rotationOwed: Boolean = false,
    val schedule: SyncSchedule? = null,
) {
    val page: HubPage
        get() = when {
            load == LoadState.Error -> HubPage.Error
            status == null -> HubPage.Loading
            else -> pageOf(status)
        }

    val stop: StopKind?
        get() = status?.stoppedBy?.let(::stopKindOf)

    val keyNotice: Boolean
        get() = status?.recoveryKey != null && status.recoveryKey != RecoveryKeyNotice.None

    val failure: ErrorCode?
        get() = (activity as? SyncActivity.Failed)?.code

    private fun pageOf(current: SyncStatus): HubPage = when (current.state) {
        SyncState.NotConfigured -> HubPage.NotConfigured

        SyncState.SignedOut -> HubPage.SignedOut

        SyncState.IdentityUnknown -> HubPage.IdentityUnknown

        SyncState.SignOutUnfinished -> HubPage.SignOutUnfinished

        SyncState.SignedIn, SyncState.Resuming ->
            if (current.stoppedBy == ErrorCode.SyncAccountDeleted) HubPage.AccountDeleted else HubPage.Account
    }
}

fun deleteConfirmed(typed: CharSequence): Boolean =
    typed.trim().toString().equals(SyncUiConstants.DELETE_WORD, ignoreCase = true)

fun stopKindOf(code: ErrorCode): StopKind = when (code) {
    ErrorCode.SyncDeviceRevoked, ErrorCode.SyncKeyEpochChanged, ErrorCode.SyncSignInReplacesData ->
        StopKind.SignInAgain

    is ErrorCode.SyncTamperSuspected ->
        if (code.check == SyncTamperCheck.Rollback) StopKind.Rollback else StopKind.Tampered

    else -> StopKind.Other
}
