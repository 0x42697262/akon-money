package com.wineff.akonmoney.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.SyncClientInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private const val RETRY_WAIT = 30L
private const val MILLIS_PER_SECOND = 1_000L
private const val BACKED_OFF_RUNS = 3
private const val START_MILLIS = 1_800_000_000_000L
private const val RUN_WAIT_SECONDS = 30L
private const val POLL_MILLIS = 10L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SyncWorkTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before
    fun initWorkManager() {
        val config = Configuration.Builder().setExecutor(SynchronousExecutor()).build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
    }

    private fun infos(name: String): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWork(name).get()

    @Test
    fun `the plan is exponential backoff from 30 s, a run 10 s after a request, any network unless told otherwise`() {
        assertEquals(BackoffPolicy.EXPONENTIAL, SyncWorkPlan.BACKOFF_POLICY)
        assertEquals(RETRY_WAIT, SyncWorkPlan.BACKOFF_SECONDS)
        assertEquals(10L, SyncWorkPlan.AFTER_REQUEST_DELAY_SECONDS)
        assertEquals(NetworkType.CONNECTED, SyncWorkPlan.network(SyncSchedule()))
        assertEquals(NetworkType.UNMETERED, SyncWorkPlan.network(SyncSchedule(mobileData = false)))
    }

    @Test
    fun `each background check has its interval, the shortest being WorkManager's minimum, and off has none`() {
        val intervals =
            mapOf(
                BackgroundCheck.FifteenMinutes to PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS,
                BackgroundCheck.Hourly to TimeUnit.HOURS.toMillis(1),
                BackgroundCheck.SixHours to TimeUnit.HOURS.toMillis(6),
                BackgroundCheck.TwelveHours to TimeUnit.HOURS.toMillis(12),
                BackgroundCheck.Daily to TimeUnit.DAYS.toMillis(1),
                BackgroundCheck.Off to null,
            )
        assertEquals(TimeUnit.MINUTES.toMillis(15), PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS)
        assertEquals(BackgroundCheck.entries.toSet(), intervals.keys)
        intervals.forEach { (check, millis) -> assertEquals(millis, SyncWorkPlan.intervalMillis(check), check.name) }
    }

    @Test
    fun `each background check schedules the periodic run at its interval`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        BackgroundCheck.entries.filter { it != BackgroundCheck.Off }.forEach { check ->
            scheduling.schedulePeriodic(SyncSchedule(backgroundCheck = check))
            val info = infos(SyncConstants.WORK_PERIODIC).single { it.state == WorkInfo.State.ENQUEUED }
            assertEquals(SyncWorkPlan.intervalMillis(check), info.periodicityInfo?.repeatIntervalMillis, check.name)
        }
    }

    @Test
    fun `a changed schedule updates the periodic run in place with its new interval and conditions`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.schedulePeriodic(SyncSchedule())
        val first = infos(SyncConstants.WORK_PERIODIC).single()
        assertEquals(TimeUnit.HOURS.toMillis(1), first.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        assertFalse(first.constraints.requiresCharging())
        scheduling.schedulePeriodic(
            SyncSchedule(backgroundCheck = BackgroundCheck.SixHours, mobileData = false, onlyWhileCharging = true),
        )
        val updated = infos(SyncConstants.WORK_PERIODIC).single()
        assertEquals(first.id, updated.id)
        assertEquals(WorkInfo.State.ENQUEUED, updated.state)
        assertEquals(TimeUnit.HOURS.toMillis(6), updated.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.UNMETERED, updated.constraints.requiredNetworkType)
        assertTrue(updated.constraints.requiresCharging())
    }

    @Test
    fun `turning the background check off cancels only the periodic run, and turning it on again schedules it`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.schedulePeriodic(SyncSchedule())
        scheduling.requestSync()
        scheduling.schedulePeriodic(SyncSchedule(backgroundCheck = BackgroundCheck.Off))
        assertEquals(WorkInfo.State.CANCELLED, infos(SyncConstants.WORK_PERIODIC).single().state)
        assertEquals(WorkInfo.State.ENQUEUED, infos(SyncConstants.WORK_NOW).single().state)
        scheduling.schedulePeriodic(SyncSchedule(backgroundCheck = BackgroundCheck.Daily))
        val again = infos(SyncConstants.WORK_PERIODIC).single { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(TimeUnit.DAYS.toMillis(1), again.periodicityInfo?.repeatIntervalMillis)
    }

    @Test
    fun `a requested run follows the schedule's network and charging conditions`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.requestSync(0, SyncSchedule(mobileData = false, onlyWhileCharging = true))
        val strict = infos(SyncConstants.WORK_NOW).single()
        assertEquals(NetworkType.UNMETERED, strict.constraints.requiredNetworkType)
        assertTrue(strict.constraints.requiresCharging())
        assertEquals(0L, strict.initialDelayMillis)
        scheduling.requestSync(RETRY_WAIT, SyncSchedule())
        val relaxed = infos(SyncConstants.WORK_NOW).single { it.state == WorkInfo.State.ENQUEUED }
        assertEquals(NetworkType.CONNECTED, relaxed.constraints.requiredNetworkType)
        assertFalse(relaxed.constraints.requiresCharging())
    }

    @Test
    fun `a request enqueues one delayed run on a connected network and a newer request replaces it`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.requestSync()
        val first = infos(SyncConstants.WORK_NOW).single()
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        assertEquals(TimeUnit.SECONDS.toMillis(SyncWorkPlan.AFTER_REQUEST_DELAY_SECONDS), first.initialDelayMillis)
        scheduling.requestSync(RETRY_WAIT)
        val replacing = infos(SyncConstants.WORK_NOW).single()
        assertTrue(replacing.id != first.id)
        assertEquals(TimeUnit.SECONDS.toMillis(RETRY_WAIT), replacing.initialDelayMillis)
        val old = WorkManager.getInstance(context).getWorkInfoById(first.id).get()?.state
        assertTrue(old == null || old == WorkInfo.State.CANCELLED, "the replaced run is gone, was $old")
    }

    @Test
    fun `the periodic run is kept when asked again, every hour on a connected network, and both stop on cancel`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.schedulePeriodic(SyncSchedule())
        val first = infos(SyncConstants.WORK_PERIODIC).single()
        scheduling.schedulePeriodic(SyncSchedule())
        assertEquals(first.id, infos(SyncConstants.WORK_PERIODIC).single().id)
        assertEquals(TimeUnit.HOURS.toMillis(1), first.periodicityInfo?.repeatIntervalMillis)
        assertEquals(NetworkType.CONNECTED, first.constraints.requiredNetworkType)
        scheduling.requestSync()
        scheduling.cancelAll()
        assertEquals(WorkInfo.State.CANCELLED, infos(SyncConstants.WORK_PERIODIC).single().state)
        assertEquals(WorkInfo.State.CANCELLED, infos(SyncConstants.WORK_NOW).single().state)
    }

    @Test
    fun `a wait beyond the maximum is scheduled at the maximum instead of overflowing`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.requestSync(Long.MAX_VALUE / MILLIS_PER_SECOND)
        val run = infos(SyncConstants.WORK_NOW).single()
        assertEquals(TimeUnit.SECONDS.toMillis(SyncWorkPlan.MAX_DELAY_SECONDS), run.initialDelayMillis)
    }

    @Test
    fun `a failing run backs off exponentially from 30 s`() {
        val client = WorkerClient(FfiErrorCode.SyncNetworkFailed)
        val sync =
            SyncRepositoryImpl(fakeRunner(FakeStore(), Dispatchers.IO), true, { client }, NoScheduling, ::emptyList)
        val clock = SteppedClock()
        val config = Configuration.Builder()
            .setExecutor(SynchronousExecutor())
            .setClock(clock)
            .setWorkerFactory(SyncWorkerFactory { sync })
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, config)
        val work = WorkManager.getInstance(context)
        val driver = checkNotNull(WorkManagerTestInitHelper.getTestDriver(context))
        WorkManagerSyncScheduling { work }.requestSync(0)
        val id = infos(SyncConstants.WORK_NOW).single().id
        repeat(BACKED_OFF_RUNS) { run ->
            clock.now += TimeUnit.HOURS.toMillis(1)
            driver.setAllConstraintsMet(id)
            awaitRetried(work, id, run + 1)
        }
        val info = checkNotNull(work.getWorkInfoById(id).get())
        assertEquals(BACKED_OFF_RUNS, info.runAttemptCount)
        val wait = info.nextScheduleTimeMillis - clock.now
        assertEquals(TimeUnit.SECONDS.toMillis(RETRY_WAIT) * (1L shl (BACKED_OFF_RUNS - 1)), wait)
    }

    private fun awaitRetried(work: WorkManager, id: java.util.UUID, attempts: Int) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(RUN_WAIT_SECONDS)
        while (true) {
            val info = checkNotNull(work.getWorkInfoById(id).get())
            if (info.state == WorkInfo.State.ENQUEUED && info.runAttemptCount == attempts) return
            check(System.nanoTime() < deadline) {
                "run $attempts did not finish: ${info.state}, ${info.runAttemptCount}"
            }
            Thread.sleep(POLL_MILLIS)
        }
    }

    private class SteppedClock : androidx.work.Clock {
        var now = START_MILLIS

        override fun currentTimeMillis(): Long = now
    }

    private fun result(failure: FfiErrorCode?): ListenableWorker.Result {
        val client = WorkerClient(failure)
        val sync =
            SyncRepositoryImpl(fakeRunner(FakeStore(), Dispatchers.IO), true, { client }, NoScheduling, ::emptyList)
        val worker = TestListenableWorkerBuilder<SyncWorker>(context).setWorkerFactory(
            SyncWorkerFactory {
                sync
            },
        ).build()
        return runBlocking { worker.doWork() }
    }

    @Test
    fun `the worker succeeds, retries a transient failure, and stops on one that needs the user`() {
        assertIs<ListenableWorker.Result.Success>(result(null))
        assertIs<ListenableWorker.Result.Retry>(result(FfiErrorCode.SyncNetworkFailed))
        assertIs<ListenableWorker.Result.Failure>(result(FfiErrorCode.SyncDeviceRevoked))
        assertIs<ListenableWorker.Result.Failure>(result(FfiErrorCode.SyncServerFailed))
        assertIs<ListenableWorker.Result.Success>(result(FfiErrorCode.SyncRateLimited(RETRY_WAIT)))
        assertIs<ListenableWorker.Result.Success>(result(FfiErrorCode.SyncNotSignedIn))
    }

    private class WorkerClient(private val failure: FfiErrorCode?) : SyncClientInterface by UnusedClient {
        override fun setZone(zoneId: String) = Unit

        override fun syncNow(): com.wineff.akonmoney.ffi.SyncRunOut {
            failure?.let { throw FfiException.Storage(it, "detail") }
            return com.wineff.akonmoney.ffi.SyncRunOut(0uL, 0uL, false, emptyList())
        }
    }

    private object NoScheduling : SyncScheduling {
        override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) = Unit

        override fun schedulePeriodic(schedule: SyncSchedule) = Unit

        override fun cancelAll() = Unit
    }
}
