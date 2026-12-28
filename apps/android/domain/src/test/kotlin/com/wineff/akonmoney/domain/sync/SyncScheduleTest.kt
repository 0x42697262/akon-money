package com.wineff.akonmoney.domain.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class SyncScheduleTest {
    @Test
    fun `the default schedule is the one the owner approved`() {
        assertEquals(
            SyncSchedule(
                syncOnOpen = true,
                backgroundCheck = BackgroundCheck.Hourly,
                uploadAfterEdit = UploadAfterEdit.AfterTenSeconds,
                mobileData = true,
                onlyWhileCharging = false,
            ),
            SyncSchedule(),
        )
    }

    @Test
    fun `every choice the owner approved has a value`() {
        assertEquals(
            listOf("FifteenMinutes", "Hourly", "SixHours", "TwelveHours", "Daily", "Off"),
            BackgroundCheck.entries.map { it.name },
        )
        assertEquals(
            listOf("RightAway", "AfterTenSeconds", "AfterOneMinute", "OnlyOnSyncNow"),
            UploadAfterEdit.entries.map { it.name },
        )
    }
}
