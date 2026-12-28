package com.wineff.akonmoney

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf

private const val NOT_CONFIGURED = "sync is not configured in this test build"

class FakeSyncRepository : SyncRepository {
    override val configured: Boolean = false
    val statusFlow = MutableStateFlow(SyncStatus(SyncState.NotConfigured, 0, 0, 0, RecoveryKeyNotice.None, null, 0))
    val scheduleFlow = MutableStateFlow(SyncSchedule())

    private fun refused(): Nothing = throw DomainError.Validation(ErrorCode.SyncNotConfigured, NOT_CONFIGURED)

    override fun status(): Flow<SyncStatus> = statusFlow

    override fun activity(): Flow<SyncActivity> = flowOf(SyncActivity.Idle)

    override suspend fun assessPassphrase(passphrase: CharArray, accountName: String): PassphraseAssessment = refused()

    override suspend fun checkRecoveryKey(recoveryKey: CharArray) = refused()

    override suspend fun normalizeAccountName(accountName: String): String = refused()

    override suspend fun signUp(accountName: String, inviteCode: CharArray, passphrase: CharArray): SignedUp = refused()

    override suspend fun signIn(
        accountName: String,
        passphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult = refused()

    override suspend fun recover(
        accountName: String,
        recoveryKey: CharArray,
        newPassphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult = refused()

    override suspend fun confirmRecoveryKey(lastGroup: CharArray) = refused()

    override suspend fun forgetShownRecoveryKey() = Unit

    override suspend fun replaceRecoveryKey(passphrase: CharArray): CharArray = refused()

    override suspend fun changePassphrase(current: CharArray, new: CharArray, signOutOthers: Boolean) = refused()

    override suspend fun markRotationOwed(): Boolean = refused()

    override suspend fun clearRotationOwed() = refused()

    override suspend fun rotateKeys(passphrase: CharArray): CharArray = refused()

    override suspend fun devices(): List<SyncDevice> = refused()

    override suspend fun revokeDevice(passphrase: CharArray, deviceId: String) = refused()

    override suspend fun deleteAccount(passphrase: CharArray) = refused()

    override suspend fun signOut(discardUnpushed: Boolean) = refused()

    override suspend fun resetServer(
        loginPassphrase: CharArray,
        newPassphrase: CharArray,
        keepConfirmed: Boolean,
    ): CharArray = refused()

    override suspend fun resetServerWithRecoveryKey(recoveryKey: CharArray, newPassphrase: CharArray): CharArray =
        refused()

    override suspend fun syncNow(): SyncActivity = SyncActivity.Failed(ErrorCode.SyncNotConfigured)

    override suspend fun requestSync() = Unit

    override fun schedule(): Flow<SyncSchedule> = scheduleFlow

    override suspend fun setSchedule(schedule: SyncSchedule) {
        scheduleFlow.value = schedule
    }

    override suspend fun oversizedValues(): List<OversizedValue> = emptyList()

    override suspend fun removeSettingWithBackup(key: String): String = refused()

    override suspend fun automaticBackups(): List<AutomaticBackup> = emptyList()

    override suspend fun deleteAutomaticBackup(fileName: String) = refused()

    override suspend fun exportAutomaticBackup(fileName: String, target: FileLocation): Long = refused()

    override fun notices(): List<ThirdPartyNotice> = emptyList()
}
