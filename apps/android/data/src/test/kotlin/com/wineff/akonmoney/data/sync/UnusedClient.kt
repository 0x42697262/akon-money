package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.ffi.AutomaticBackupOut
import com.wineff.akonmoney.ffi.DeviceOut
import com.wineff.akonmoney.ffi.OversizedValueOut
import com.wineff.akonmoney.ffi.SignInConfirmations
import com.wineff.akonmoney.ffi.SignInOut
import com.wineff.akonmoney.ffi.SignedUpOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncRunOut
import com.wineff.akonmoney.ffi.SyncStatusOut

object UnusedClient : SyncClientInterface {
    private fun unused(): Nothing = throw UnsupportedOperationException()

    override fun automaticBackups(): List<AutomaticBackupOut> = unused()

    override fun changePassphrase(currentPassphrase: ByteArray, newPassphrase: ByteArray, signOutOthers: Boolean) =
        unused()

    override fun confirmRecoveryKey(lastGroup: ByteArray) = unused()

    override fun deleteAccount(passphrase: ByteArray) = unused()

    override fun deleteAutomaticBackup(fileName: String) = unused()

    override fun devices(): List<DeviceOut> = unused()

    override fun forgetShownRecoveryKey() = unused()

    override fun hasUnpushed(): Boolean = unused()

    override fun oversizedValues(): List<OversizedValueOut> = unused()

    override fun pull(): SyncRunOut = unused()

    override fun push(): SyncRunOut = unused()

    override fun recover(
        accountName: String,
        recoveryKey: ByteArray,
        newPassphrase: ByteArray,
        confirm: SignInConfirmations,
    ): SignInOut = unused()

    override fun removeSettingWithBackup(key: String): String = unused()

    override fun replaceRecoveryKey(passphrase: ByteArray): ByteArray = unused()

    override fun resetServer(loginPassphrase: ByteArray, newPassphrase: ByteArray, keepConfirmed: Boolean): ByteArray =
        unused()

    override fun resetServerWithRecoveryKey(recoveryKey: ByteArray, newPassphrase: ByteArray): ByteArray = unused()

    override fun revokeDevice(passphrase: ByteArray, deviceId: String) = unused()

    override fun rotateKeys(passphrase: ByteArray): ByteArray = unused()

    override fun setZone(zoneId: String) = unused()

    override fun signIn(accountName: String, passphrase: ByteArray, confirm: SignInConfirmations): SignInOut = unused()

    override fun signOut(discardUnpushed: Boolean) = unused()

    override fun signUpWithInvite(accountName: String, inviteCode: ByteArray, passphrase: ByteArray): SignedUpOut =
        unused()

    override fun status(): SyncStatusOut = unused()

    override fun syncNow(): SyncRunOut = unused()
}
