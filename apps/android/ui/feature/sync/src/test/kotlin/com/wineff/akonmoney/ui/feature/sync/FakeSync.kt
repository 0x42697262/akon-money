package com.wineff.akonmoney.ui.feature.sync

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.snapshots.Snapshot
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SignedUp
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncDevice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

const val KEY = "ABCDE-FGHJK-MNPQR-STVWX-YZ012-34567-89ABC-DEFGH-JKMNP-QRSTV-WXY00"
const val LAST_GROUP = "WXY00"
const val GOOD_PASSPHRASE = "lantern orbit pickle seventeen"
const val WEAK_PASSPHRASE = "password1234"
const val SERVER = "https://sync.example.org"
const val SYNTHETIC = "synthetic sync failure"

fun status(
    state: SyncState = SyncState.SignedIn,
    unpushed: Long = 0,
    stoppedBy: ErrorCode? = null,
    notice: RecoveryKeyNotice = RecoveryKeyNotice.None,
    pendingRebase: Long = 0,
    rotationOwed: Boolean = false,
) = SyncStatus(state, unpushed, 2, 40, notice, "juan", pendingRebase, stoppedBy, rotationOwed)

fun TextFieldState.type(text: String) {
    setTextAndPlaceCursorAtEnd(text)
    Snapshot.sendApplyNotifications()
}

class Call(val name: String, val secrets: List<String>, val values: List<Any?> = emptyList())

class FakeSync(initial: SyncStatus = status(SyncState.SignedOut)) : SyncRepository {
    override val configured: Boolean = true
    override val serverAddress: String = SERVER
    val statusFlow = MutableStateFlow(initial)
    val activityFlow = MutableStateFlow<SyncActivity>(SyncActivity.Idle)
    val scheduleFlow = MutableStateFlow(SyncSchedule())
    val calls = mutableListOf<Call>()
    val heldSecrets = mutableListOf<CharArray>()
    val heldInvites = mutableListOf<CharArray>()
    val invites = mutableListOf<String>()
    val shownKeys = mutableListOf<CharArray>()
    val failures = mutableMapOf<String, ErrorCode>()
    val signInResults = ArrayDeque<SignInResult>()
    var syncResult: SyncActivity = SyncActivity.Done(5, 2)
    var assessment: ((String) -> PassphraseAssessment)? = null
    var syncGate: CompletableDeferred<Unit>? = null
    var rotateGate: CompletableDeferred<Unit>? = null
    var assessContexts = mutableListOf<CoroutineContext>()
    var devices = listOf(
        SyncDevice("device-b", 1_763_000_000_000, 1_763_100_000_000, current = false),
        SyncDevice("device-a", 1_762_000_000_000, 1_763_200_000_000, current = true),
        SyncDevice("device-c", 1_761_000_000_000, null, current = false),
    )
    var oversized = listOf(OversizedValue(SyncEntityKind.Setting, "akon-money:big:v1", removable = true))

    fun named(name: String): List<Call> = calls.filter { it.name == name }

    private fun record(name: String, vararg secrets: CharArray, values: List<Any?> = emptyList()) {
        heldSecrets += secrets
        calls += Call(name, secrets.map { String(it) }, values)
        failures[name]?.let { throw DomainError.Validation(it, SYNTHETIC) }
    }

    private fun newKey(): CharArray = KEY.toCharArray().also { shownKeys += it }

    override fun status(): Flow<SyncStatus> = statusFlow

    override fun activity(): Flow<SyncActivity> = activityFlow

    override suspend fun assessPassphrase(passphrase: CharArray, accountName: String): PassphraseAssessment {
        assessContexts += currentCoroutineContext()
        record("assess", passphrase, values = listOf(accountName))
        val text = String(passphrase)
        assessment?.let { return it(text) }
        return when {
            text.length < MIN -> PassphraseAssessment(
                ErrorCode.SyncPassphraseTooShort(MIN.toLong()),
                PassphraseStrength.Weak,
                2.0,
                0.1,
            )

            text == WEAK_PASSPHRASE -> PassphraseAssessment(
                ErrorCode.SyncPassphraseBlocklisted,
                PassphraseStrength.Weak,
                1.0,
                0.0,
            )

            else -> PassphraseAssessment(null, PassphraseStrength.Strong, 16.0, 4.0e9)
        }
    }

    override suspend fun checkRecoveryKey(recoveryKey: CharArray) = record("checkKey", recoveryKey)

    override suspend fun normalizeAccountName(accountName: String): String = accountName.trim()

    override suspend fun signUp(accountName: String, inviteCode: CharArray, passphrase: CharArray): SignedUp {
        heldInvites += inviteCode
        invites += String(inviteCode)
        record("signUp", passphrase, values = listOf(accountName))
        return SignedUp(newKey(), PassphraseStrength.Strong)
    }

    override suspend fun signIn(
        accountName: String,
        passphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult {
        record("signIn", passphrase, values = listOf(accountName, confirm))
        return nextSignIn()
    }

    override suspend fun recover(
        accountName: String,
        recoveryKey: CharArray,
        newPassphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult {
        record("recover", recoveryKey, newPassphrase, values = listOf(accountName, confirm))
        return nextSignIn()
    }

    private fun nextSignIn(): SignInResult = when (val next = signInResults.removeFirstOrNull()) {
        null -> SignInResult.Joined("akon-money-before-sign-in-2026-11-15.db")
        is SignInResult.CompletedEmptyAccount -> SignInResult.CompletedEmptyAccount(newKey())
        else -> next
    }

    override suspend fun confirmRecoveryKey(lastGroup: CharArray) {
        val typed = String(lastGroup)
        record("confirmKey", lastGroup)
        if (typed != LAST_GROUP) throw DomainError.Validation(ErrorCode.SyncRecoveryKeyLastGroupWrong, SYNTHETIC)
    }

    override suspend fun forgetShownRecoveryKey() = record("forgetKey")

    override suspend fun replaceRecoveryKey(passphrase: CharArray): CharArray {
        record("replaceKey", passphrase)
        return newKey()
    }

    override suspend fun changePassphrase(current: CharArray, new: CharArray, signOutOthers: Boolean) =
        record("changePassphrase", current, new, values = listOf(signOutOthers))

    override suspend fun markRotationOwed(): Boolean {
        val fresh = !statusFlow.value.rotationOwed
        record("markOwed")
        statusFlow.value = statusFlow.value.copy(rotationOwed = true)
        return fresh
    }

    override suspend fun clearRotationOwed() {
        record("clearOwed")
        statusFlow.value = statusFlow.value.copy(rotationOwed = false)
    }

    override suspend fun rotateKeys(passphrase: CharArray): CharArray {
        rotateGate?.await()
        record("rotate", passphrase)
        statusFlow.value = statusFlow.value.copy(rotationOwed = false)
        return newKey()
    }

    override suspend fun devices(): List<SyncDevice> {
        record("devices")
        return devices
    }

    override suspend fun revokeDevice(passphrase: CharArray, deviceId: String) =
        record("revoke", passphrase, values = listOf(deviceId))

    override suspend fun deleteAccount(passphrase: CharArray) = record("delete", passphrase)

    override suspend fun signOut(discardUnpushed: Boolean) {
        record("signOut", values = listOf(discardUnpushed))
        statusFlow.value = statusFlow.value.copy(rotationOwed = false)
    }

    override suspend fun resetServer(
        loginPassphrase: CharArray,
        newPassphrase: CharArray,
        keepConfirmed: Boolean,
    ): CharArray {
        record("reset", loginPassphrase, newPassphrase, values = listOf(keepConfirmed))
        return newKey()
    }

    override suspend fun resetServerWithRecoveryKey(recoveryKey: CharArray, newPassphrase: CharArray): CharArray {
        record("resetWithKey", recoveryKey, newPassphrase)
        return newKey()
    }

    override suspend fun syncNow(): SyncActivity {
        record("syncNow")
        syncGate?.let { gate ->
            activityFlow.value = SyncActivity.Running
            gate.await()
        }
        activityFlow.value = syncResult
        return syncResult
    }

    override suspend fun requestSync() = record("requestSync")

    override fun schedule(): Flow<SyncSchedule> = scheduleFlow

    override suspend fun setSchedule(schedule: SyncSchedule) {
        record("setSchedule")
        scheduleFlow.value = schedule
    }

    override suspend fun oversizedValues(): List<OversizedValue> {
        record("oversized")
        return oversized
    }

    override suspend fun removeSettingWithBackup(key: String): String {
        record("removeSetting", values = listOf(key))
        oversized = oversized.filterNot { it.settingKey == key }
        return "akon-money-before-sign-up-2026-11-15.db"
    }

    override suspend fun automaticBackups(): List<AutomaticBackup> = emptyList()

    override suspend fun deleteAutomaticBackup(fileName: String) = record("deleteBackup", values = listOf(fileName))

    override suspend fun exportAutomaticBackup(fileName: String, target: FileLocation): Long {
        record("exportBackup", values = listOf(fileName, target))
        return 0
    }

    override fun notices(): List<ThirdPartyNotice> = emptyList()

    val assessDispatchers: List<ContinuationInterceptor?> get() = assessContexts.map { it[ContinuationInterceptor] }

    private companion object {
        const val MIN = 12
    }
}

fun CharArray.isWiped(): Boolean = all { it == '\u0000' }
