package com.wineff.akonmoney.domain.sync

import com.wineff.akonmoney.domain.model.FileLocation
import kotlinx.coroutines.flow.Flow

interface SyncRepository {
    val configured: Boolean

    val serverAddress: String? get() = null

    fun status(): Flow<SyncStatus>

    fun activity(): Flow<SyncActivity>

    suspend fun assessPassphrase(passphrase: CharArray, accountName: String): PassphraseAssessment

    suspend fun checkRecoveryKey(recoveryKey: CharArray)

    suspend fun normalizeAccountName(accountName: String): String

    suspend fun signUp(accountName: String, inviteCode: CharArray, passphrase: CharArray): SignedUp

    suspend fun signIn(accountName: String, passphrase: CharArray, confirm: SignInConfirmations): SignInResult

    suspend fun recover(
        accountName: String,
        recoveryKey: CharArray,
        newPassphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult

    suspend fun confirmRecoveryKey(lastGroup: CharArray)

    suspend fun forgetShownRecoveryKey()

    suspend fun replaceRecoveryKey(passphrase: CharArray): CharArray

    suspend fun changePassphrase(current: CharArray, new: CharArray, signOutOthers: Boolean)

    suspend fun rotateKeys(passphrase: CharArray): CharArray

    suspend fun markRotationOwed(): Boolean

    suspend fun clearRotationOwed()

    suspend fun devices(): List<SyncDevice>

    suspend fun revokeDevice(passphrase: CharArray, deviceId: String)

    suspend fun deleteAccount(passphrase: CharArray)

    suspend fun signOut(discardUnpushed: Boolean)

    suspend fun resetServer(loginPassphrase: CharArray, newPassphrase: CharArray, keepConfirmed: Boolean): CharArray

    suspend fun resetServerWithRecoveryKey(recoveryKey: CharArray, newPassphrase: CharArray): CharArray

    suspend fun syncNow(): SyncActivity

    suspend fun requestSync()

    fun schedule(): Flow<SyncSchedule>

    suspend fun setSchedule(schedule: SyncSchedule)

    suspend fun oversizedValues(): List<OversizedValue>

    suspend fun removeSettingWithBackup(key: String): String

    suspend fun automaticBackups(): List<AutomaticBackup>

    suspend fun deleteAutomaticBackup(fileName: String)

    suspend fun exportAutomaticBackup(fileName: String, target: FileLocation): Long

    fun notices(): List<ThirdPartyNotice>
}
