package com.wineff.akonmoney.data.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import java.util.concurrent.TimeUnit

class WorkManagerSyncScheduling(private val workManager: () -> WorkManager) : SyncScheduling {
    override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraintsOf(schedule))
            .setInitialDelay(delaySeconds.coerceIn(0L, SyncWorkPlan.MAX_DELAY_SECONDS), TimeUnit.SECONDS)
            .setBackoffCriteria(SyncWorkPlan.BACKOFF_POLICY, SyncWorkPlan.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager().enqueueUniqueWork(SyncConstants.WORK_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    override fun schedulePeriodic(schedule: SyncSchedule) {
        val interval = SyncWorkPlan.intervalMillis(schedule.backgroundCheck)
        if (interval == null) {
            workManager().cancelUniqueWork(SyncConstants.WORK_PERIODIC)
            return
        }
        val request = PeriodicWorkRequestBuilder<SyncWorker>(interval, TimeUnit.MILLISECONDS)
            .setConstraints(constraintsOf(schedule))
            .setBackoffCriteria(SyncWorkPlan.BACKOFF_POLICY, SyncWorkPlan.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager().enqueueUniquePeriodicWork(SyncConstants.WORK_PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    override fun cancelAll() {
        workManager().cancelUniqueWork(SyncConstants.WORK_NOW)
        workManager().cancelUniqueWork(SyncConstants.WORK_PERIODIC)
    }
}

private fun constraintsOf(schedule: SyncSchedule): Constraints = Constraints.Builder()
    .setRequiredNetworkType(SyncWorkPlan.network(schedule))
    .setRequiresCharging(schedule.onlyWhileCharging)
    .build()

class SyncWorker(context: Context, parameters: WorkerParameters, private val sync: SyncRepository) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = when (val done = sync.syncNow()) {
        is SyncActivity.Failed -> resultOf(done.code)
        else -> Result.success()
    }

    private fun resultOf(code: ErrorCode): Result = if (SyncOutcome.retryAfterSeconds(code) != null) {
        Result.success()
    } else {
        when (SyncOutcome.of(code)) {
            SyncOutcome.Done -> Result.success()
            SyncOutcome.Retry -> Result.retry()
            SyncOutcome.Stop -> Result.failure()
        }
    }
}

class SyncWorkerFactory(private val sync: () -> SyncRepository) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = if (workerClassName == SyncWorker::class.java.name) {
        SyncWorker(appContext, workerParameters, sync())
    } else {
        null
    }
}
