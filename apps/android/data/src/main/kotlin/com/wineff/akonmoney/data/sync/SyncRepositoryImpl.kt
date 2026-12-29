package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.DataMessages
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.logName
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.AutomaticBackupKind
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
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ffi.PassphraseStrengthOut
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SignInOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import java.nio.ByteBuffer
import java.nio.CharBuffer
import com.wineff.akonmoney.ffi.AutomaticBackupKind as FfiBackupKind
import com.wineff.akonmoney.ffi.SignInConfirmations as FfiConfirmations
import com.wineff.akonmoney.ffi.assessPassphrase as ffiAssessPassphrase
import com.wineff.akonmoney.ffi.checkRecoveryKey as ffiCheckRecoveryKey
import com.wineff.akonmoney.ffi.normalizeAccountName as ffiNormalizeAccountName

internal class SyncRepositoryImpl(
    private val runner: CoreRunner,
    override val configured: Boolean,
    client: () -> SyncClientInterface?,
    private val scheduler: SyncScheduling,
    private val noticeTexts: () -> List<ThirdPartyNotice>,
    private val backupFiles: AutomaticBackupFiles? = null,
    override val serverAddress: String? = null,
    private val rotationOwed: RotationOwedRecord = RotationOwedRecord(null),
    private val now: () -> Long = runner.clock::millis,
) : SyncRepository {
    private val engine: SyncClientInterface? by lazy(client)
    private val running = MutableStateFlow<SyncActivity>(SyncActivity.Idle)

    @Volatile
    private var lastEndedAtMillis: Long? = null

    override fun status(): Flow<SyncStatus> {
        if (!configured) return flowOf(NOT_CONFIGURED)
        return combine(
            runner.changes.onStart {
                emit(Unit)
            },
            running,
            rotationOwed.changes,
        ) { _, _, _ -> }.map {
            val out = runner.io { checkNotNull(engine).status() }
            val owed = runner.io { owedAfter(out.keyEpoch.toLong()) }
            val pending = runner.call { store.pendingRebaseCount() }
            SyncStatus(
                state = out.state.toDomain(),
                unpushed = out.unpushed.toLong(),
                keyEpoch = out.keyEpoch.toLong(),
                pulledSeq = out.pulledSeq.toLong(),
                recoveryKey = out.recoveryKey.toDomain(),
                accountName = out.accountName,
                pendingRebase = pending.toLong(),
                stoppedBy = out.stopped?.toDomain(),
                rotationOwed = owed,
            )
        }
    }

    override fun activity(): Flow<SyncActivity> = running.asStateFlow()

    override suspend fun assessPassphrase(passphrase: CharArray, accountName: String): PassphraseAssessment =
        withSecret(passphrase) { bytes ->
            runner.io {
                val out = ffiAssessPassphrase(bytes, accountName)
                PassphraseAssessment(
                    refusal = out.refusal?.toDomain(),
                    strength = out.strength.toDomain(),
                    guessesLog10 = out.guessesLog10,
                    offlineSeconds = out.offlineSeconds,
                )
            }
        }

    override suspend fun checkRecoveryKey(recoveryKey: CharArray) =
        withSecret(recoveryKey) { bytes -> runner.io { ffiCheckRecoveryKey(bytes) } }

    override suspend fun normalizeAccountName(accountName: String): String =
        runner.io { ffiNormalizeAccountName(accountName) }

    override suspend fun signUp(accountName: String, inviteCode: CharArray, passphrase: CharArray): SignedUp =
        flow { client ->
            withSecret(inviteCode) { invite ->
                withSecret(passphrase) { bytes ->
                    val out = client.signUpWithInvite(accountName, invite, bytes)
                    SignedUp(charsOf(out.recoveryKey), out.strength.toDomain())
                }
            }
        }.also { scheduler.schedulePeriodic(savedSchedule()) }

    override suspend fun signIn(
        accountName: String,
        passphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult = flow { client ->
        withSecret(passphrase) { bytes -> client.signIn(accountName, bytes, confirm.toFfi()).toDomain() }
    }.also { scheduler.schedulePeriodic(savedSchedule()) }

    override suspend fun recover(
        accountName: String,
        recoveryKey: CharArray,
        newPassphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult = flow { client ->
        withSecret(recoveryKey) { key ->
            withSecret(newPassphrase) { passphrase ->
                client.recover(accountName, key, passphrase, confirm.toFfi()).toDomain()
            }
        }
    }.also { scheduler.schedulePeriodic(savedSchedule()) }

    override suspend fun confirmRecoveryKey(lastGroup: CharArray) = flow { client ->
        withSecret(lastGroup) { bytes -> client.confirmRecoveryKey(bytes) }
    }

    override suspend fun forgetShownRecoveryKey() = flow { client -> client.forgetShownRecoveryKey() }

    override suspend fun replaceRecoveryKey(passphrase: CharArray): CharArray = flow { client ->
        withSecret(passphrase) { bytes -> charsOf(client.replaceRecoveryKey(bytes)) }
    }

    override suspend fun changePassphrase(current: CharArray, new: CharArray, signOutOthers: Boolean) = flow { client ->
        withSecret(current) { old -> withSecret(new) { fresh -> client.changePassphrase(old, fresh, signOutOthers) } }
    }

    override suspend fun rotateKeys(passphrase: CharArray): CharArray = flow { client ->
        withSecret(passphrase) { bytes -> charsOf(client.rotateKeys(bytes)) }
    }.also { runner.io { rotationOwed.clear() } }

    override suspend fun markRotationOwed(): Boolean =
        flow { client -> rotationOwed.mark(client.status().keyEpoch.toLong()) }

    override suspend fun clearRotationOwed() = runner.io { rotationOwed.clear() }

    private fun owedAfter(keyEpoch: Long): Boolean {
        val owedAt = rotationOwed.owedAtEpoch() ?: return false
        if (keyEpoch > owedAt) rotationOwed.clear()
        return keyEpoch <= owedAt
    }

    override suspend fun devices(): List<SyncDevice> = flow { client ->
        client.devices().map { device ->
            SyncDevice(device.deviceId, device.createdAtMs.toLong(), device.lastSeenAtMs?.toLong(), device.current)
        }
    }

    override suspend fun revokeDevice(passphrase: CharArray, deviceId: String) = flow { client ->
        withSecret(passphrase) { bytes -> client.revokeDevice(bytes, deviceId) }
    }

    override suspend fun deleteAccount(passphrase: CharArray) = flow { client ->
        withSecret(passphrase) { bytes -> client.deleteAccount(bytes) }
    }.also { endAccount() }

    override suspend fun signOut(discardUnpushed: Boolean) =
        flow { client -> client.signOut(discardUnpushed) }.also { endAccount() }

    private suspend fun endAccount() {
        scheduler.cancelAll()
        runner.io { rotationOwed.clear() }
    }

    override suspend fun resetServer(
        loginPassphrase: CharArray,
        newPassphrase: CharArray,
        keepConfirmed: Boolean,
    ): CharArray = flow { client ->
        withSecret(loginPassphrase) { login ->
            withSecret(newPassphrase) { fresh -> charsOf(client.resetServer(login, fresh, keepConfirmed)) }
        }
    }.also { runner.io { rotationOwed.clear() } }

    override suspend fun resetServerWithRecoveryKey(recoveryKey: CharArray, newPassphrase: CharArray): CharArray =
        flow { client ->
            withSecret(recoveryKey) { key ->
                withSecret(newPassphrase) { fresh -> charsOf(client.resetServerWithRecoveryKey(key, fresh)) }
            }
        }.also { runner.io { rotationOwed.clear() } }

    override suspend fun syncNow(): SyncActivity {
        running.value = SyncActivity.Running
        var result: SyncActivity = SyncActivity.Idle
        try {
            val run = flow { client ->
                client.setZone(runner.onSession { zoneId() })
                client.syncNow()
            }
            result = SyncActivity.Done(run.pulled.toLong(), run.pushed.toLong())
        } catch (failure: DomainError) {
            result = SyncActivity.Failed(failure.code)
            SyncOutcome.retryAfterSeconds(failure.code)?.let { seconds ->
                scheduler.requestSync(boundedDelay(seconds), savedSchedule())
            }
        } finally {
            lastEndedAtMillis = now()
            running.value = result
        }
        return result
    }

    override fun schedule(): Flow<SyncSchedule> = runner.observe { scheduleIn(appStateValues()) }.distinctUntilChanged()

    override suspend fun setSchedule(schedule: SyncSchedule) {
        val before = savedSchedule()
        runner.write { store.putAppState(PreferenceKeys.SYNC_SCHEDULE, SyncScheduleCodec.encode(schedule)) }
        if (!configured || !signedInAndNotStopped()) return
        scheduler.schedulePeriodic(schedule)
        if (before.uploadAfterEdit == UploadAfterEdit.OnlyOnSyncNow) queueWaitingUpload(schedule)
    }

    private suspend fun queueWaitingUpload(schedule: SyncSchedule) {
        val seconds = SyncWorkPlan.uploadDelaySeconds(schedule.uploadAfterEdit) ?: return
        if (asking { client -> client.hasUnpushed() }) scheduler.requestSync(seconds, schedule)
    }

    internal suspend fun onAppOpened() {
        if (!configured || !signedInAndNotStopped()) return
        val schedule = savedSchedule()
        scheduler.schedulePeriodic(schedule)
        if (schedule.syncOnOpen && running.value != SyncActivity.Running && !endedRecently()) {
            scheduler.requestSync(SyncWorkPlan.ON_OPEN_DELAY_SECONDS, schedule)
        }
    }

    internal suspend fun onLocalWrite() {
        if (!configured || !asking { client -> client.hasUnpushed() }) return
        val schedule = savedSchedule()
        SyncWorkPlan.uploadDelaySeconds(schedule.uploadAfterEdit)?.let { seconds ->
            scheduler.requestSync(seconds, schedule)
        }
    }

    private fun endedRecently(): Boolean =
        lastEndedAtMillis?.let { ended -> now() - ended < SyncWorkPlan.ON_OPEN_MIN_INTERVAL_MILLIS } ?: false

    private suspend fun signedInAndNotStopped(): Boolean =
        wantsSync { status -> status.stateIsActive() && status.stopped == null }

    private suspend fun savedSchedule(): SyncSchedule = try {
        runner.call { scheduleIn(appStateValues()) }
    } catch (_: DomainError) {
        SyncSchedule()
    }

    private suspend fun wantsSync(check: (SyncStatusOut) -> Boolean): Boolean =
        asking { client -> check(client.status()) }

    private suspend fun asking(question: (SyncClientInterface) -> Boolean): Boolean = try {
        runner.io { engine?.let(question) ?: false }
    } catch (failure: DomainError) {
        runner.log.record(
            LogLevel.Warn,
            SyncConstants.LOG_SERVICE,
            SyncConstants.CHECK_FAILED_EVENT,
            mapOf(SyncConstants.CODE_FIELD to failure.code.logName()),
        )
        false
    }

    override suspend fun oversizedValues(): List<OversizedValue> = flow { client ->
        client.oversizedValues().map { value ->
            val key = value.settingKey
            OversizedValue(
                kind = value.kind.toDomain(),
                settingKey = key,
                removable = value.removable,
                screen = key?.let(SettingScreens::of),
            )
        }
    }

    override suspend fun removeSettingWithBackup(key: String): String = flow { client ->
        client.removeSettingWithBackup(key).substringAfterLast(SyncConstants.BACKUP_PATH_SEPARATOR)
    }

    override suspend fun automaticBackups(): List<AutomaticBackup> = runner.io {
        if (!configured) throw notConfigured()
        val client = engine ?: throw notConfigured()
        client.automaticBackups().map { backup ->
            AutomaticBackup(backup.fileName, backup.kind.toDomain(), backup.bytes.toLong())
        }
    }

    override suspend fun deleteAutomaticBackup(fileName: String) =
        flow { client -> client.deleteAutomaticBackup(fileName) }

    override suspend fun exportAutomaticBackup(fileName: String, target: FileLocation): Long {
        val files = backupFiles ?: throw notConfigured()
        val listed = automaticBackups().any { it.fileName == fileName }
        if (!listed) throw DomainError.NotFound(DataMessages.BACKUP_NOT_LISTED)
        return runner.io { files.copy(fileName, target) }
    }

    override fun notices(): List<ThirdPartyNotice> = noticeTexts()

    private suspend fun <T> flow(block: (SyncClientInterface) -> T): T {
        if (!configured) throw notConfigured()
        return runner.syncing { block(engine ?: throw notConfigured()) }
    }

    private fun notConfigured() = DomainError.Validation(ErrorCode.SyncNotConfigured, DataMessages.SYNC_NOT_CONFIGURED)

    private companion object {
        val NOT_CONFIGURED = SyncStatus(SyncState.NotConfigured, 0, 0, 0, RecoveryKeyNotice.None, null, 0)
    }
}

private fun scheduleIn(values: Map<String, String>): SyncSchedule =
    SyncScheduleCodec.decode(values[PreferenceKeys.SYNC_SCHEDULE])

internal fun boundedDelay(seconds: Long): Long = seconds.coerceIn(1L, SyncWorkPlan.MAX_DELAY_SECONDS)

internal inline fun <T> withSecret(secret: CharArray, block: (ByteArray) -> T): T {
    val buffer = ByteArray(secret.size * SyncConstants.SECRET_BYTES_PER_CHAR)
    val encoded = ByteBuffer.wrap(buffer)
    val encoder = Charsets.UTF_8.newEncoder()
    val read = encoder.encode(CharBuffer.wrap(secret), encoded, true)
    val flushed = encoder.flush(encoded)
    if (read.isError || flushed.isError) {
        buffer.fill(0)
        throw DomainError.Validation(ErrorCode.SyncCryptoFailed, DataMessages.SECRET_NOT_TEXT)
    }
    val bytes = buffer.copyOf(encoded.position())
    buffer.fill(0)
    return try {
        block(bytes)
    } finally {
        bytes.fill(0)
    }
}

internal fun charsOf(bytes: ByteArray): CharArray {
    val decoded: CharBuffer = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes))
    val chars = CharArray(decoded.remaining())
    decoded.get(chars)
    if (decoded.hasArray()) decoded.array().fill(0.toChar())
    bytes.fill(0)
    return chars
}

private fun SignInConfirmations.toFfi() = FfiConfirmations(replaceLocalData, becomeAccountData)

private fun SignInOut.toDomain(): SignInResult = when (this) {
    is SignInOut.Joined -> SignInResult.Joined(backupPath?.substringAfterLast(SyncConstants.BACKUP_PATH_SEPARATOR))
    is SignInOut.Rejoined -> SignInResult.Rejoined(kept.toLong(), replaced.toLong(), clamped.toLong())
    is SignInOut.CompletedEmptyAccount -> SignInResult.CompletedEmptyAccount(charsOf(recoveryKey))
}

private fun SyncStateOut.toDomain(): SyncState = when (this) {
    SyncStateOut.SIGNED_OUT -> SyncState.SignedOut
    SyncStateOut.SIGNED_IN -> SyncState.SignedIn
    SyncStateOut.RESUMING -> SyncState.Resuming
    SyncStateOut.IDENTITY_UNKNOWN -> SyncState.IdentityUnknown
    SyncStateOut.SIGN_OUT_UNFINISHED -> SyncState.SignOutUnfinished
}

private fun RecoveryKeyNoticeOut.toDomain(): RecoveryKeyNotice = when (this) {
    RecoveryKeyNoticeOut.NONE -> RecoveryKeyNotice.None
    RecoveryKeyNoticeOut.REPLACE_UNCONFIRMED -> RecoveryKeyNotice.ReplaceUnconfirmed
    RecoveryKeyNoticeOut.NEVER_CONFIRMED -> RecoveryKeyNotice.NeverConfirmed
}

private fun PassphraseStrengthOut.toDomain(): PassphraseStrength = when (this) {
    PassphraseStrengthOut.WEAK -> PassphraseStrength.Weak
    PassphraseStrengthOut.FAIR -> PassphraseStrength.Fair
    PassphraseStrengthOut.STRONG -> PassphraseStrength.Strong
}

private fun FfiBackupKind.toDomain(): AutomaticBackupKind = when (this) {
    FfiBackupKind.BEFORE_SIGN_IN -> AutomaticBackupKind.BeforeSignIn
    FfiBackupKind.BEFORE_REJOIN -> AutomaticBackupKind.BeforeRejoin
    FfiBackupKind.BEFORE_SIGN_UP -> AutomaticBackupKind.BeforeSignUp
}

private fun SyncState.isActive(): Boolean = this == SyncState.SignedIn || this == SyncState.Resuming

private fun SyncStatusOut.stateIsActive(): Boolean = state.toDomain().isActive()

internal fun syncAfterLocalWrites(writes: Flow<Unit>, onWrite: suspend () -> Unit, scope: CoroutineScope) {
    writes.onEach { onWrite() }.launchIn(scope)
}
