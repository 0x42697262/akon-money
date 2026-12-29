package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SignInOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncRunOut
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode
import com.wineff.akonmoney.ffi.SignInConfirmations as FfiConfirmations

private const val START_MILLIS = 1_800_000_000_000L
private const val JUST_UNDER_A_MINUTE_MILLIS = 59_000L
private const val JUST_OVER_A_MINUTE_MILLIS = 61_000L
private const val RUN_WAIT_SECONDS = 10L
private const val SIXTY_SECONDS = 60L
private const val CORRUPT = "{not json"

private class ScheduleClient : SyncClientInterface by UnusedClient {
    var state = SyncStateOut.SIGNED_IN
    var stopped: FfiErrorCode? = null
    var unpushed = false
    var runs = 0
    var onRun: () -> Unit = {}

    override fun status(): SyncStatusOut =
        SyncStatusOut(state, 0uL, 1u, 0uL, RecoveryKeyNoticeOut.NONE, "juan", stopped)

    override fun hasUnpushed(): Boolean = unpushed

    override fun setZone(zoneId: String) = Unit

    override fun syncNow(): SyncRunOut {
        runs++
        onRun()
        return SyncRunOut(0uL, 0uL, false, emptyList())
    }

    override fun signOut(discardUnpushed: Boolean) = Unit

    override fun signIn(accountName: String, passphrase: ByteArray, confirm: FfiConfirmations): SignInOut =
        SignInOut.Joined(null)
}

private class RecordingScheduler : SyncScheduling {
    val requests = mutableListOf<Pair<Long, SyncSchedule>>()
    val periodic = mutableListOf<SyncSchedule>()
    var cancels = 0

    override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) {
        requests += delaySeconds to schedule
    }

    override fun schedulePeriodic(schedule: SyncSchedule) {
        periodic += schedule
    }

    override fun cancelAll() {
        cancels++
    }
}

class SyncScheduleRepositoryTest {
    private val store = FakeStore()
    private val client = ScheduleClient()
    private val scheduler = RecordingScheduler()
    private var now = START_MILLIS
    private val dispatcher = StandardTestDispatcher()

    private fun repository(configured: Boolean = true, runnerDispatcher: CoroutineDispatcher = dispatcher) =
        SyncRepositoryImpl(
            runner = fakeRunner(store, runnerDispatcher),
            configured = configured,
            client = { client.takeIf { configured } },
            scheduler = scheduler,
            noticeTexts = ::emptyList,
            now = { now },
        )

    @Test
    fun `the schedule is saved under its key and read back`() {
        val sync = repository()
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.Daily, mobileData = false)
        runTest(dispatcher) {
            assertEquals(SyncSchedule(), sync.schedule().first())
            sync.setSchedule(chosen)
            assertEquals(SyncScheduleCodec.encode(chosen), store.appState[PreferenceKeys.SYNC_SCHEDULE])
            assertEquals(chosen, sync.schedule().first())
        }
    }

    @Test
    fun `a corrupt saved schedule reads as the defaults and is never overwritten by reading`() {
        store.appState[PreferenceKeys.SYNC_SCHEDULE] = CORRUPT
        val sync = repository()
        runTest(dispatcher) {
            assertEquals(SyncSchedule(), sync.schedule().first())
            sync.onAppOpened()
            assertEquals(CORRUPT, store.appState[PreferenceKeys.SYNC_SCHEDULE])
            assertEquals(listOf(SyncSchedule()), scheduler.periodic)
        }
    }

    @Test
    fun `changing the schedule while signed in reschedules the background check at once`() {
        val sync = repository()
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.Off, onlyWhileCharging = true)
        runTest(dispatcher) {
            sync.setSchedule(chosen)
            assertEquals(listOf(chosen), scheduler.periodic)
        }
    }

    @Test
    fun `changing the schedule while signed out or stopped saves it and schedules nothing`() {
        val sync = repository()
        runTest(dispatcher) {
            client.state = SyncStateOut.SIGNED_OUT
            sync.setSchedule(SyncSchedule(backgroundCheck = BackgroundCheck.SixHours))
            client.state = SyncStateOut.SIGNED_IN
            client.stopped = FfiErrorCode.SyncDeviceRevoked
            sync.setSchedule(SyncSchedule(backgroundCheck = BackgroundCheck.TwelveHours))
            assertEquals(emptyList(), scheduler.periodic)
            assertEquals(BackgroundCheck.TwelveHours, sync.schedule().first().backgroundCheck)
        }
    }

    @Test
    fun `signing in schedules the background check with the saved schedule`() {
        val sync = repository()
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.FifteenMinutes)
        runTest(dispatcher) {
            client.state = SyncStateOut.SIGNED_OUT
            sync.setSchedule(chosen)
            client.state = SyncStateOut.SIGNED_IN
            sync.signIn("juan", "secret".toCharArray(), SignInConfirmations())
            assertEquals(listOf(chosen), scheduler.periodic)
        }
    }

    @Test
    fun `turning uploads back on with changes waiting queues an upload with the new wait and conditions`() {
        val sync = repository()
        val chosen =
            SyncSchedule(
                backgroundCheck = BackgroundCheck.Off,
                uploadAfterEdit = UploadAfterEdit.AfterOneMinute,
                mobileData = false,
                onlyWhileCharging = true,
            )
        runTest(dispatcher) {
            sync.setSchedule(chosen.copy(uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow))
            client.unpushed = true
            sync.setSchedule(chosen)
            assertEquals(listOf(SIXTY_SECONDS to chosen), scheduler.requests)
        }
    }

    @Test
    fun `a schedule change queues no upload unless uploads come back on with changes waiting`() {
        val sync = repository()
        val manual = SyncSchedule(uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow)
        runTest(dispatcher) {
            sync.setSchedule(manual)
            sync.setSchedule(SyncSchedule())
            client.unpushed = true
            sync.setSchedule(SyncSchedule(uploadAfterEdit = UploadAfterEdit.RightAway))
            sync.setSchedule(manual)
            sync.setSchedule(manual.copy(backgroundCheck = BackgroundCheck.Daily))
            client.state = SyncStateOut.SIGNED_OUT
            sync.setSchedule(SyncSchedule())
            sync.setSchedule(manual)
            client.state = SyncStateOut.SIGNED_IN
            client.stopped = FfiErrorCode.SyncDeviceRevoked
            sync.setSchedule(SyncSchedule())
            assertEquals(emptyList(), scheduler.requests)
        }
    }

    @Test
    fun `an edit uploads after the chosen wait, with the schedule's conditions, and never on only Sync now`() {
        val sync = repository()
        client.unpushed = true
        val waits =
            mapOf(
                UploadAfterEdit.RightAway to 0L,
                UploadAfterEdit.AfterTenSeconds to 10L,
                UploadAfterEdit.AfterOneMinute to 60L,
            )
        runTest(dispatcher) {
            waits.forEach { (upload, seconds) ->
                val chosen = SyncSchedule(uploadAfterEdit = upload, mobileData = false)
                sync.setSchedule(chosen)
                scheduler.requests.clear()
                sync.onLocalWrite()
                assertEquals(listOf(seconds to chosen), scheduler.requests, upload.name)
            }
            sync.setSchedule(SyncSchedule(uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow))
            scheduler.requests.clear()
            sync.onLocalWrite()
            assertEquals(emptyList(), scheduler.requests)
        }
    }

    @Test
    fun `opening the app syncs at once and reapplies the background check`() {
        val sync = repository()
        runTest(dispatcher) {
            sync.onAppOpened()
            assertEquals(listOf(SyncWorkPlan.ON_OPEN_DELAY_SECONDS to SyncSchedule()), scheduler.requests)
            assertEquals(listOf(SyncSchedule()), scheduler.periodic)
        }
        assertEquals(0L, SyncWorkPlan.ON_OPEN_DELAY_SECONDS)
    }

    @Test
    fun `opening the app within a minute of the last sync does not sync again`() {
        val sync = repository()
        runTest(dispatcher) {
            sync.syncNow()
            now += JUST_UNDER_A_MINUTE_MILLIS
            sync.onAppOpened()
            assertEquals(emptyList(), scheduler.requests)
            now += JUST_OVER_A_MINUTE_MILLIS - JUST_UNDER_A_MINUTE_MILLIS
            sync.onAppOpened()
            assertEquals(1, scheduler.requests.size)
        }
        assertEquals(TimeUnit.MINUTES.toMillis(1), SyncWorkPlan.ON_OPEN_MIN_INTERVAL_MILLIS)
    }

    @Test
    fun `opening the app while a sync runs does not start another`() = runBlocking {
        val sync = repository(runnerDispatcher = Dispatchers.IO)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        client.onRun = {
            entered.countDown()
            release.await(RUN_WAIT_SECONDS, TimeUnit.SECONDS)
        }
        val run = launch(Dispatchers.Default) { sync.syncNow() }
        assertTrue(entered.await(RUN_WAIT_SECONDS, TimeUnit.SECONDS))
        sync.onAppOpened()
        release.countDown()
        run.join()
        assertEquals(emptyList(), scheduler.requests)
        assertEquals(1, client.runs)
    }

    @Test
    fun `opening the app does nothing when signed out, stopped, not configured, or sync on open is off`() {
        runTest(dispatcher) {
            val sync = repository()
            client.state = SyncStateOut.SIGNED_OUT
            sync.onAppOpened()
            client.state = SyncStateOut.IDENTITY_UNKNOWN
            sync.onAppOpened()
            client.state = SyncStateOut.SIGNED_IN
            client.stopped = FfiErrorCode.SyncDeviceRevoked
            sync.onAppOpened()
            repository(configured = false).onAppOpened()
            assertEquals(emptyList(), scheduler.requests)
            assertEquals(emptyList(), scheduler.periodic)
            client.stopped = null
            sync.setSchedule(SyncSchedule(syncOnOpen = false))
            scheduler.periodic.clear()
            sync.onAppOpened()
            assertEquals(emptyList(), scheduler.requests)
            assertEquals(listOf(SyncSchedule(syncOnOpen = false)), scheduler.periodic)
            assertEquals(0, client.runs)
        }
    }

    @Test
    fun `a rate limit retries with the schedule's conditions`() {
        val sync = repository()
        val chosen = SyncSchedule(mobileData = false, onlyWhileCharging = true)
        client.onRun = {
            throw FfiException.Storage(FfiErrorCode.SyncRateLimited(30L), "detail")
        }
        runTest(dispatcher) {
            sync.setSchedule(chosen)
            sync.syncNow()
            assertEquals(listOf(30L to chosen), scheduler.requests)
        }
    }

    @Test
    fun `signing out cancels the scheduled work`() {
        val sync = repository()
        runTest(dispatcher) {
            sync.signOut(discardUnpushed = false)
            assertEquals(1, scheduler.cancels)
        }
    }
}
