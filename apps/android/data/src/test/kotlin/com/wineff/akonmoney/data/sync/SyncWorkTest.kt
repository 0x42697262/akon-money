package com.wineff.akonmoney.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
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
    fun `the plan is a connected network and exponential backoff from 30 s, a run 10 s after a request, every 6 h`() {
        assertEquals(NetworkType.CONNECTED, SyncWorkPlan.NETWORK)
        assertEquals(BackoffPolicy.EXPONENTIAL, SyncWorkPlan.BACKOFF_POLICY)
        assertEquals(RETRY_WAIT, SyncWorkPlan.BACKOFF_SECONDS)
        assertEquals(10L, SyncWorkPlan.AFTER_REQUEST_DELAY_SECONDS)
        assertEquals(6L, SyncWorkPlan.PERIODIC_HOURS)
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
    fun `the periodic run is kept when asked again, every 6 hours on a connected network, and both stop on cancel`() {
        val scheduling = WorkManagerSyncScheduling { WorkManager.getInstance(context) }
        scheduling.schedulePeriodic()
        val first = infos(SyncConstants.WORK_PERIODIC).single()
        scheduling.schedulePeriodic()
        assertEquals(first.id, infos(SyncConstants.WORK_PERIODIC).single().id)
        assertEquals(TimeUnit.HOURS.toMillis(SyncWorkPlan.PERIODIC_HOURS), first.periodicityInfo?.repeatIntervalMillis)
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
        override fun requestSync(delaySeconds: Long) = Unit

        override fun schedulePeriodic() = Unit

        override fun cancelAll() = Unit
    }
}
