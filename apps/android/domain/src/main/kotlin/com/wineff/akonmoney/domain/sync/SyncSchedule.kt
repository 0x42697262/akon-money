package com.wineff.akonmoney.domain.sync

enum class BackgroundCheck { FifteenMinutes, Hourly, SixHours, TwelveHours, Daily, Off }

enum class UploadAfterEdit { RightAway, AfterTenSeconds, AfterOneMinute, OnlyOnSyncNow }

data class SyncSchedule(
    val syncOnOpen: Boolean = DEFAULT_SYNC_ON_OPEN,
    val backgroundCheck: BackgroundCheck = DEFAULT_BACKGROUND_CHECK,
    val uploadAfterEdit: UploadAfterEdit = DEFAULT_UPLOAD_AFTER_EDIT,
    val mobileData: Boolean = DEFAULT_MOBILE_DATA,
    val onlyWhileCharging: Boolean = DEFAULT_ONLY_WHILE_CHARGING,
) {
    companion object {
        const val DEFAULT_SYNC_ON_OPEN = true
        val DEFAULT_BACKGROUND_CHECK = BackgroundCheck.Hourly
        val DEFAULT_UPLOAD_AFTER_EDIT = UploadAfterEdit.AfterTenSeconds
        const val DEFAULT_MOBILE_DATA = true
        const val DEFAULT_ONLY_WHILE_CHARGING = false
    }
}
