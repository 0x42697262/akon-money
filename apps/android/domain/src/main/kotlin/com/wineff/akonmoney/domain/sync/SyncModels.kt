package com.wineff.akonmoney.domain.sync

import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind

enum class SyncState { NotConfigured, SignedOut, SignedIn, Resuming, IdentityUnknown, SignOutUnfinished }

enum class RecoveryKeyNotice { None, ReplaceUnconfirmed, NeverConfirmed }

data class SyncStatus(
    val state: SyncState,
    val unpushed: Long,
    val keyEpoch: Long,
    val pulledSeq: Long,
    val recoveryKey: RecoveryKeyNotice,
    val accountName: String?,
    val pendingRebase: Long,
    val stoppedBy: ErrorCode? = null,
    val rotationOwed: Boolean = false,
)

enum class PassphraseStrength { Weak, Fair, Strong }

data class PassphraseAssessment(
    val refusal: ErrorCode?,
    val strength: PassphraseStrength,
    val guessesLog10: Double,
    val offlineSeconds: Double,
)

data class SignInConfirmations(val replaceLocalData: Boolean = false, val becomeAccountData: Boolean = false)

sealed interface SignInResult {
    data class Joined(val backupFileName: String?) : SignInResult

    data class Rejoined(val kept: Long, val replaced: Long, val clamped: Long) : SignInResult

    class CompletedEmptyAccount(val recoveryKey: CharArray) : SignInResult
}

class SignedUp(val recoveryKey: CharArray, val strength: PassphraseStrength)

data class SyncDevice(val id: String, val createdAtMillis: Long, val lastSeenAtMillis: Long?, val current: Boolean)

enum class AutomaticBackupKind { BeforeSignIn, BeforeRejoin, BeforeSignUp }

enum class SettingScreen {
    Tags,
    Settings,
    Currency,
    Insights,
    Projection,
    CompareTags,
    UnusualSpending,
    Scenarios,
    Momentum,
    Impulse,
    LifestyleInflation,
    CsvExport,
}

data class OversizedValue(
    val kind: SyncEntityKind,
    val settingKey: String?,
    val removable: Boolean = false,
    val screen: SettingScreen? = null,
)

data class AutomaticBackup(val fileName: String, val kind: AutomaticBackupKind, val bytes: Long)

sealed interface SyncActivity {
    data object Idle : SyncActivity

    data object Running : SyncActivity

    data class Done(val pulled: Long, val pushed: Long) : SyncActivity

    data class Failed(val code: ErrorCode) : SyncActivity
}

data class ThirdPartyNotice(val component: String, val license: String, val text: String)
