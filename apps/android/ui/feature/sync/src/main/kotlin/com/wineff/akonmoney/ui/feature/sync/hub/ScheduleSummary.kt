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

@Composable
internal fun upToDateSummary(schedule: SyncSchedule): String = when {
    schedule.runsOnItsOwn ->
        stringResource(
            R.string.sync_status_auto_detail,
            stringResource(checkText(schedule.backgroundCheck)),
            stringResource(uploadText(schedule.uploadAfterEdit)),
        )

    schedule.syncOnOpen -> stringResource(R.string.sync_status_open_detail)

    else -> stringResource(R.string.sync_status_manual_detail)
}

@Composable
internal fun waitingSummary(schedule: SyncSchedule): String = stringResource(
    when {
        !schedule.runsOnItsOwn && schedule.syncOnOpen -> R.string.sync_status_waiting_open_detail
        !schedule.runsOnItsOwn -> R.string.sync_status_waiting_manual_detail
        schedule.uploadAfterEdit == UploadAfterEdit.OnlyOnSyncNow -> R.string.sync_status_waiting_check_detail
        !schedule.mobileData && schedule.onlyWhileCharging -> R.string.sync_status_waiting_wifi_charging_detail
        !schedule.mobileData -> R.string.sync_status_waiting_wifi_detail
        schedule.onlyWhileCharging -> R.string.sync_status_waiting_charging_detail
        else -> R.string.sync_status_waiting_detail
    },
)

private val SyncSchedule.runsOnItsOwn: Boolean
    get() = backgroundCheck != BackgroundCheck.Off || uploadAfterEdit != UploadAfterEdit.OnlyOnSyncNow

private fun uploadText(upload: UploadAfterEdit): Int = when (upload) {
    UploadAfterEdit.RightAway -> R.string.sync_status_upload_now
    UploadAfterEdit.AfterTenSeconds -> R.string.sync_status_upload_10s
    UploadAfterEdit.AfterOneMinute -> R.string.sync_status_upload_1m
    UploadAfterEdit.OnlyOnSyncNow -> R.string.sync_status_upload_with_check
}
