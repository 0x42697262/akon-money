package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ffi.AutomaticBackupOut
import com.wineff.akonmoney.ffi.DeviceOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.PassphraseStrengthOut
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SignInOut
import com.wineff.akonmoney.ffi.SignedUpOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncRunOut
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode
import com.wineff.akonmoney.ffi.SignInConfirmations as FfiConfirmations

private const val KEY = "ABCDE-FGHIJ"

private class FakeClient : SyncClientInterface {
    val seen = mutableListOf<ByteArray>()
    var confirmations: FfiConfirmations? = null
    var returned: ByteArray = KEY.toByteArray()
    var runFailure: FfiException? = null
    var runs = 0

    override fun automaticBackups(): List<AutomaticBackupOut> = emptyList()

    override fun changePassphrase(currentPassphrase: ByteArray, newPassphrase: ByteArray, signOutOthers: Boolean) {
        seen += currentPassphrase
        seen += newPassphrase
    }

    override fun confirmRecoveryKey(lastGroup: String) = Unit

    override fun deleteAccount(passphrase: ByteArray) {
        seen += passphrase
    }

    override fun deleteAutomaticBackup(fileName: String) = Unit

    override fun devices(): List<DeviceOut> = listOf(DeviceOut("d", 1uL, null, true))

    override fun forgetShownRecoveryKey() = Unit

    override fun pull(): SyncRunOut = syncNow()

    override fun push(): SyncRunOut = syncNow()

    override fun recover(
        accountName: String,
        recoveryKey: ByteArray,
        newPassphrase: ByteArray,
        confirm: FfiConfirmations,
    ): SignInOut {
        seen += recoveryKey
        seen += newPassphrase
        return SignInOut.Rejoined(1uL, 0uL, 0uL)
    }

    override fun replaceRecoveryKey(passphrase: ByteArray): ByteArray {
        seen += passphrase
        return returned
    }

    override fun resetServer(loginPassphrase: ByteArray, newPassphrase: ByteArray, keepConfirmed: Boolean): ByteArray =
        returned

    override fun resetServerWithRecoveryKey(recoveryKey: ByteArray, newPassphrase: ByteArray): ByteArray = returned

    override fun revokeDevice(passphrase: ByteArray, deviceId: String) {
        seen += passphrase
    }

    override fun rotateKeys(passphrase: ByteArray): ByteArray = returned

    override fun setZone(zoneId: String) = Unit

    override fun signIn(accountName: String, passphrase: ByteArray, confirm: FfiConfirmations): SignInOut {
        seen += passphrase.copyOf()
        seen += passphrase
        confirmations = confirm
        return SignInOut.Joined("/private/backups/akon-money-before-sign-in-2026-11-15.db")
    }

    override fun signOut(discardUnpushed: Boolean) = Unit

    override fun signUp(accountName: String, passphrase: ByteArray): SignedUpOut {
        seen += passphrase
        return SignedUpOut(returned, PassphraseStrengthOut.STRONG)
    }

    override fun status(): SyncStatusOut =
        SyncStatusOut(SyncStateOut.SIGNED_IN, 2uL, 1u, 9uL, RecoveryKeyNoticeOut.NONE, "juan")

    override fun syncNow(): SyncRunOut {
        runs++
        runFailure?.let { throw it }
        return SyncRunOut(3uL, 1uL, false, emptyList())
    }
}

private class CountingScheduler : SyncScheduling {
    var requests = 0
    var periodic = 0

    override fun requestSync() {
        requests++
    }

    override fun schedulePeriodic() {
        periodic++
    }

    override fun cancelAll() = Unit
}

class SyncRepositoryTest {
    private fun repository(client: SyncClientInterface?, scheduler: SyncScheduling = CountingScheduler()) =
        StandardTestDispatcher().let { dispatcher ->
            dispatcher to
                SyncRepositoryImpl(fakeRunner(FakeStore(), dispatcher), client != null, {
                    client
                }, scheduler, ::emptyList)
        }

    @Test
    fun `a build without sync configured says so and refuses every flow with its code`() {
        val (dispatcher, sync) = repository(null)
        runTest(dispatcher) {
            assertFalse(sync.configured)
            assertEquals(SyncState.NotConfigured, sync.status().first().state)
            val refused = assertFailsWith<DomainError> {
                sync.signIn("juan", "secret".toCharArray(), SignInConfirmations())
            }
            assertEquals(ErrorCode.SyncNotConfigured, refused.code)
        }
    }

    @Test
    fun `a passphrase crosses as utf-8 bytes that are wiped after the call, with the confirmations`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            val typed = "pässphrase".toCharArray()
            val result = sync.signIn("juan", typed, SignInConfirmations(replaceLocalData = true))
            assertContentEquals("pässphrase".toByteArray(Charsets.UTF_8), client.seen[0])
            assertTrue(client.seen[1].all { it == 0.toByte() })
            assertTrue(client.confirmations?.replaceLocalData == true)
            assertEquals(SignInResult.Joined("akon-money-before-sign-in-2026-11-15.db"), result)
        }
    }

    @Test
    fun `a recovery key comes back as characters and its bytes are wiped`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            val signedUp = sync.signUp("juan", "secret".toCharArray())
            assertContentEquals(KEY.toCharArray(), signedUp.recoveryKey)
            assertEquals(PassphraseStrength.Strong, signedUp.strength)
            assertTrue(client.returned.all { it == 0.toByte() })
        }
    }

    @Test
    fun `a sync run reports its activity, and a failure is its code`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            assertEquals(SyncActivity.Done(3, 1), sync.syncNow())
            assertEquals(SyncActivity.Done(3, 1), sync.activity().first())
            client.runFailure = FfiException.Storage(FfiErrorCode.SyncNetworkFailed, "detail")
            assertEquals(SyncActivity.Failed(ErrorCode.SyncNetworkFailed), sync.syncNow())
            assertIs<SyncActivity.Failed>(sync.activity().first())
            assertEquals(SyncState.SignedIn, sync.status().first().state)
            assertEquals(2, sync.status().first().unpushed)
        }
    }

    @Test
    fun `asking for a sync goes through the scheduler`() {
        val scheduler = CountingScheduler()
        val (dispatcher, sync) = repository(FakeClient(), scheduler)
        runTest(dispatcher) {
            sync.requestSync()
            assertEquals(1, scheduler.requests)
        }
    }
}
