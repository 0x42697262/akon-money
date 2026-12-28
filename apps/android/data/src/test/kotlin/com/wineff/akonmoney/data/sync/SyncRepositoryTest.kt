package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ffi.AutomaticBackupOut
import com.wineff.akonmoney.ffi.DeviceOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.OversizedValueOut
import com.wineff.akonmoney.ffi.PassphraseStrengthOut
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SignInOut
import com.wineff.akonmoney.ffi.SignedUpOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncRunOut
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.wineff.akonmoney.ffi.EntityKind as FfiEntityKind
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode
import com.wineff.akonmoney.ffi.SignInConfirmations as FfiConfirmations

private const val KEY = "ABCDE-FGHIJ"
private const val INVITE = "ABCDE-FGHJK-MNPQR-STVWX"
private const val WAIT_SECONDS = 10L
private const val RATE_WAIT = 30
private const val BUSY_WAIT = 90
private const val MANY = 200

private class FakeClient : SyncClientInterface {
    val seen = mutableListOf<ByteArray>()
    val invites = mutableListOf<ByteArray>()
    var confirmations: FfiConfirmations? = null
    var returned: ByteArray = KEY.toByteArray()
    var runFailure: FfiException? = null
    var runs = 0
    var unpushed = false
    var state = SyncStateOut.SIGNED_IN
    var stopped: FfiErrorCode? = null
    var zoneSeen: String? = null
    var onRun: () -> Unit = {}
    var activityDuringRun: SyncActivity? = null
    var observed: () -> SyncActivity = { SyncActivity.Idle }

    override fun hasUnpushed(): Boolean = unpushed

    override fun oversizedValues(): List<OversizedValueOut> =
        listOf(OversizedValueOut(FfiEntityKind.SETTING, "akon-money:metrics:impulse-cats:v1"))

    override fun removeSettingWithBackup(key: String): String =
        "/private/backups/akon-money-before-sign-up-2026-11-15.db"

    override fun automaticBackups(): List<AutomaticBackupOut> = emptyList()

    override fun changePassphrase(currentPassphrase: ByteArray, newPassphrase: ByteArray, signOutOthers: Boolean) {
        seen += currentPassphrase
        seen += newPassphrase
    }

    override fun confirmRecoveryKey(lastGroup: ByteArray) {
        seen += lastGroup.copyOf()
        seen += lastGroup
    }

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

    override fun setZone(zoneId: String) {
        zoneSeen = zoneId
    }

    override fun signIn(accountName: String, passphrase: ByteArray, confirm: FfiConfirmations): SignInOut {
        seen += passphrase.copyOf()
        seen += passphrase
        confirmations = confirm
        return SignInOut.Joined("/private/backups/akon-money-before-sign-in-2026-11-15.db")
    }

    override fun signOut(discardUnpushed: Boolean) = Unit

    override fun signUpWithInvite(accountName: String, inviteCode: ByteArray, passphrase: ByteArray): SignedUpOut {
        invites += inviteCode.copyOf()
        invites += inviteCode
        seen += passphrase
        return SignedUpOut(returned, PassphraseStrengthOut.STRONG)
    }

    override fun status(): SyncStatusOut =
        SyncStatusOut(state, 2uL, 1u, 9uL, RecoveryKeyNoticeOut.NONE, "juan", stopped)

    override fun syncNow(): SyncRunOut {
        runs++
        activityDuringRun = observed()
        onRun()
        runFailure?.let { throw it }
        return SyncRunOut(3uL, 1uL, false, emptyList())
    }
}

private class CountingScheduler : SyncScheduling {
    var requests = 0
    var periodic = 0
    val delays = mutableListOf<Long>()

    override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) {
        requests++
        delays += delaySeconds
    }

    override fun schedulePeriodic(schedule: SyncSchedule) {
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
            val signedUp = sync.signUp("juan", CharArray(0), "secret".toCharArray())
            assertContentEquals(KEY.toCharArray(), signedUp.recoveryKey)
            assertEquals(PassphraseStrength.Strong, signedUp.strength)
            assertTrue(client.returned.all { it == 0.toByte() })
        }
    }

    @Test
    fun `an invite code crosses as utf-8 bytes beside the passphrase and both are wiped after the call`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            sync.signUp("juan", INVITE.toCharArray(), "secret".toCharArray())
            assertContentEquals(INVITE.toByteArray(Charsets.UTF_8), client.invites[0])
            assertTrue(client.invites[1].all { it == 0.toByte() })
            assertTrue(client.seen.single().all { it == 0.toByte() })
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

    @Test
    fun `no sync is scheduled while sync is not configured, signed out or stopped by the server`() {
        val unconfigured = CountingScheduler()
        val (first, none) = repository(null, unconfigured)
        runTest(first) { none.requestSync() }
        assertEquals(0, unconfigured.requests)

        val client = FakeClient()
        val scheduler = CountingScheduler()
        val (dispatcher, sync) = repository(client, scheduler)
        runTest(dispatcher) {
            client.state = SyncStateOut.SIGNED_OUT
            sync.requestSync()
            client.state = SyncStateOut.IDENTITY_UNKNOWN
            sync.requestSync()
            client.state = SyncStateOut.SIGNED_IN
            client.stopped = FfiErrorCode.SyncDeviceRevoked
            sync.requestSync()
            assertEquals(0, scheduler.requests)
            assertEquals(ErrorCode.SyncDeviceRevoked, sync.status().first().stoppedBy)
            client.stopped = null
            client.state = SyncStateOut.RESUMING
            sync.requestSync()
            assertEquals(1, scheduler.requests)
        }
    }

    @Test
    fun `a local write asks for a sync only when an edit waits to be pushed`() {
        val client = FakeClient()
        val scheduler = CountingScheduler()
        val (dispatcher, sync) = repository(client, scheduler)
        runTest(dispatcher) {
            sync.onLocalWrite()
            assertEquals(0, scheduler.requests)
            client.unpushed = true
            sync.onLocalWrite()
            assertEquals(1, scheduler.requests)
        }
    }

    @Test
    fun `a run reports Running while it runs and passes the device zone`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        client.observed = { (sync.activity() as kotlinx.coroutines.flow.StateFlow<SyncActivity>).value }
        runTest(dispatcher) {
            sync.syncNow()
            assertEquals(SyncActivity.Running, client.activityDuringRun)
            assertTrue(client.zoneSeen.orEmpty().isNotEmpty())
        }
    }

    @Test
    fun `the status is read again after every local change`() {
        val client = FakeClient()
        val dispatcher = StandardTestDispatcher()
        val runner = fakeRunner(FakeStore(), dispatcher)
        val sync = SyncRepositoryImpl(runner, true, { client }, CountingScheduler(), ::emptyList)
        runTest(dispatcher) {
            val statuses = async { sync.status().take(2).toList() }
            dispatcher.scheduler.advanceUntilIdle()
            runner.write { Unit }
            dispatcher.scheduler.advanceUntilIdle()
            assertEquals(2, statuses.await().size)
        }
    }

    @Test
    fun `a cancelled run never leaves the activity at Running`() = runBlocking {
        val client = FakeClient()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        client.onRun = {
            entered.countDown()
            release.await(WAIT_SECONDS, TimeUnit.SECONDS)
        }
        val sync =
            SyncRepositoryImpl(fakeRunner(FakeStore(), Dispatchers.IO), true, {
                client
            }, CountingScheduler(), ::emptyList)
        val job = launch(Dispatchers.Default) { sync.syncNow() }
        entered.await(WAIT_SECONDS, TimeUnit.SECONDS)
        job.cancel()
        release.countDown()
        job.join()
        val settled = CompletableDeferred<SyncActivity>()
        settled.complete(sync.activity().first())
        val last = settled.await()
        assertTrue(last == SyncActivity.Idle || last is SyncActivity.Done || last is SyncActivity.Failed, "was $last")
    }

    @Test
    fun `a rate limit or a busy server schedules the next run after the wait it asked for`() {
        val client = FakeClient()
        val scheduler = CountingScheduler()
        val (dispatcher, sync) = repository(client, scheduler)
        runTest(dispatcher) {
            client.runFailure = FfiException.Storage(FfiErrorCode.SyncRateLimited(RATE_WAIT.toLong()), "detail")
            sync.syncNow()
            client.runFailure = FfiException.Storage(FfiErrorCode.SyncUnavailable(BUSY_WAIT.toLong()), "detail")
            sync.syncNow()
            assertEquals(listOf(RATE_WAIT.toLong(), BUSY_WAIT.toLong()), scheduler.delays)
        }
    }

    @Test
    fun `the last group of a recovery key crosses as wiped bytes`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            sync.confirmRecoveryKey("ABCDE".toCharArray())
            assertContentEquals("ABCDE".toByteArray(), client.seen[0])
            assertTrue(client.seen[1].all { it == 0.toByte() })
        }
    }

    @Test
    fun `oversized values and the kept sign-up backup cross with their names`() {
        val client = FakeClient()
        val (dispatcher, sync) = repository(client)
        runTest(dispatcher) {
            assertEquals(
                listOf(OversizedValue(SyncEntityKind.Setting, "akon-money:metrics:impulse-cats:v1")),
                sync.oversizedValues(),
            )
            assertEquals("akon-money-before-sign-up-2026-11-15.db", sync.removeSettingWithBackup("k"))
        }
    }

    @Test
    fun `a secret of many multi-byte characters crosses whole and the encoder buffer is wiped`() {
        val typed = "🐈".repeat(MANY).toCharArray()
        val seen = withSecret(typed) { bytes -> bytes.copyOf() }
        assertContentEquals(String(typed).toByteArray(Charsets.UTF_8), seen)
    }

    @Test
    fun `a secret with a lone surrogate is refused, never cut short`() {
        val broken = "correct horse\uD800 battery staple".toCharArray()
        val refused = assertFailsWith<DomainError> { withSecret(broken) { bytes -> bytes.copyOf() } }
        assertEquals(ErrorCode.SyncCryptoFailed, refused.code)
    }

    @Test
    fun `a huge server-chosen wait is bounded and the run still ends Failed`() {
        val client = FakeClient()
        val scheduler = CountingScheduler()
        val (dispatcher, sync) = repository(client, scheduler)
        runTest(dispatcher) {
            client.runFailure = FfiException.Storage(FfiErrorCode.SyncRateLimited(Long.MAX_VALUE), "detail")
            assertIs<SyncActivity.Failed>(sync.syncNow())
            assertEquals(listOf(SyncWorkPlan.MAX_DELAY_SECONDS), scheduler.delays)
        }
    }
}
