package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ui.feature.sync.R

@Composable
internal fun scheduleSummary(schedule: SyncSchedule): String {
    val parts =
        listOfNotNull(
            stringResource(checkText(schedule.backgroundCheck)),
            stringResource(R.string.sync_schedule_wifi_only).takeIf { !schedule.mobileData },
            stringResource(R.string.sync_schedule_charging).takeIf { schedule.onlyWhileCharging },
            stringResource(R.string.sync_schedule_no_open).takeIf { !schedule.syncOnOpen },
            stringResource(R.string.sync_schedule_manual_upload)
                .takeIf { schedule.uploadAfterEdit == UploadAfterEdit.OnlyOnSyncNow },
        )
    return parts.joinToString(stringResource(R.string.sync_schedule_separator))
}

private fun checkText(check: BackgroundCheck): Int = when (check) {
    BackgroundCheck.FifteenMinutes -> R.string.sync_schedule_check_15m
    BackgroundCheck.Hourly -> R.string.sync_schedule_check_1h
    BackgroundCheck.SixHours -> R.string.sync_schedule_check_6h
    BackgroundCheck.TwelveHours -> R.string.sync_schedule_check_12h
    BackgroundCheck.Daily -> R.string.sync_schedule_check_daily
    BackgroundCheck.Off -> R.string.sync_schedule_check_off
}
