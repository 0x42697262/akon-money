package com.wineff.akonmoney.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncRepository
import java.util.concurrent.TimeUnit

class WorkManagerSyncScheduling(private val workManager: () -> WorkManager) : SyncScheduling {
    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    override fun requestSync() {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInitialDelay(SyncConstants.AFTER_WRITE_DELAY_SECONDS, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SyncConstants.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager().enqueueUniqueWork(SyncConstants.WORK_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    override fun schedulePeriodic() {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(SyncConstants.PERIODIC_HOURS, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, SyncConstants.BACKOFF_SECONDS, TimeUnit.SECONDS)
            .build()
        workManager().enqueueUniquePeriodicWork(SyncConstants.WORK_PERIODIC, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    override fun cancelAll() {
        workManager().cancelUniqueWork(SyncConstants.WORK_NOW)
        workManager().cancelUniqueWork(SyncConstants.WORK_PERIODIC)
    }
}

class SyncWorker(context: Context, parameters: WorkerParameters, private val sync: SyncRepository) :
    CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = when (val done = sync.syncNow()) {
        is SyncActivity.Failed -> when (SyncOutcome.of(done.code)) {
            SyncOutcome.Done -> Result.success()
            SyncOutcome.Retry -> Result.retry()
            SyncOutcome.Stop -> Result.failure()
        }

        else -> Result.success()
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
