package com.wineff.akonmoney.data.sync

import androidx.work.BackoffPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import java.util.concurrent.TimeUnit

interface SyncScheduling {
    fun requestSync(
        delaySeconds: Long = SyncWorkPlan.AFTER_REQUEST_DELAY_SECONDS,
        schedule: SyncSchedule = SyncSchedule(),
    )

    fun schedulePeriodic(schedule: SyncSchedule = SyncSchedule())

    fun cancelAll()
}

object SyncWorkPlan {
    const val AFTER_REQUEST_DELAY_SECONDS = 10L
    const val RIGHT_AWAY_SECONDS = 0L
    const val AFTER_ONE_MINUTE_SECONDS = 60L
    const val ON_OPEN_DELAY_SECONDS = 0L
    const val ON_OPEN_MIN_INTERVAL_MILLIS = 60_000L
    const val HOURLY_HOURS = 1L
    const val SIX_HOURS = 6L
    const val TWELVE_HOURS = 12L
    const val DAILY_DAYS = 1L
    const val BACKOFF_SECONDS = 30L
    const val MAX_DELAY_SECONDS = 86_400L
    val BACKOFF_POLICY: BackoffPolicy = BackoffPolicy.EXPONENTIAL

    fun network(schedule: SyncSchedule): NetworkType =
        if (schedule.mobileData) NetworkType.CONNECTED else NetworkType.UNMETERED

    fun intervalMillis(check: BackgroundCheck): Long? = when (check) {
        BackgroundCheck.FifteenMinutes -> PeriodicWorkRequest.MIN_PERIODIC_INTERVAL_MILLIS
        BackgroundCheck.Hourly -> TimeUnit.HOURS.toMillis(HOURLY_HOURS)
        BackgroundCheck.SixHours -> TimeUnit.HOURS.toMillis(SIX_HOURS)
        BackgroundCheck.TwelveHours -> TimeUnit.HOURS.toMillis(TWELVE_HOURS)
        BackgroundCheck.Daily -> TimeUnit.DAYS.toMillis(DAILY_DAYS)
        BackgroundCheck.Off -> null
    }

    fun uploadDelaySeconds(upload: UploadAfterEdit): Long? = when (upload) {
        UploadAfterEdit.RightAway -> RIGHT_AWAY_SECONDS
        UploadAfterEdit.AfterTenSeconds -> AFTER_REQUEST_DELAY_SECONDS
        UploadAfterEdit.AfterOneMinute -> AFTER_ONE_MINUTE_SECONDS
        UploadAfterEdit.OnlyOnSyncNow -> null
    }
}
