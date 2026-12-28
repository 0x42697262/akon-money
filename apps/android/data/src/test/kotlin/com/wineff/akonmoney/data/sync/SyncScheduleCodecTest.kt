package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SYNC_CONSTANTS = "../../../crates/sync/src/constants.rs"
private const val DEVICE_ONLY_LIST = "pub const DEVICE_ONLY_KEYS"
private const val LIST_END = "];"

class SyncScheduleCodecTest {
    @Test
    fun `the schedule lives under its own new device-only key`() {
        assertEquals("akon-money:sync-schedule:v1", PreferenceKeys.SYNC_SCHEDULE)
        val constants = File(SYNC_CONSTANTS).readText()
        val list = constants.substringAfter(DEVICE_ONLY_LIST).substringBefore(LIST_END)
        assertTrue("\"${PreferenceKeys.SYNC_SCHEDULE}\"" in list, list)
    }

    @Test
    fun `the default schedule encodes to an exact byte format`() {
        assertEquals(
            """{"sync_on_open":true,"background_check":"1h","upload_after_edit":"10s",""" +
                """"mobile_data":true,"only_while_charging":false}""",
            SyncScheduleCodec.encode(SyncSchedule()),
        )
    }

    @Test
    fun `every choice has its own stored word and round-trips`() {
        val checks =
            mapOf(
                BackgroundCheck.FifteenMinutes to "15m",
                BackgroundCheck.Hourly to "1h",
                BackgroundCheck.SixHours to "6h",
                BackgroundCheck.TwelveHours to "12h",
                BackgroundCheck.Daily to "24h",
                BackgroundCheck.Off to "off",
            )
        val uploads =
            mapOf(
                UploadAfterEdit.RightAway to "now",
                UploadAfterEdit.AfterTenSeconds to "10s",
                UploadAfterEdit.AfterOneMinute to "1m",
                UploadAfterEdit.OnlyOnSyncNow to "manual",
            )
        assertEquals(BackgroundCheck.entries.toSet(), checks.keys)
        assertEquals(UploadAfterEdit.entries.toSet(), uploads.keys)
        checks.forEach { (check, word) ->
            val schedule = SyncSchedule(backgroundCheck = check)
            val encoded = SyncScheduleCodec.encode(schedule)
            assertTrue("\"background_check\":\"$word\"" in encoded, encoded)
            assertEquals(schedule, SyncScheduleCodec.decode(encoded))
        }
        uploads.forEach { (upload, word) ->
            val schedule = SyncSchedule(uploadAfterEdit = upload)
            val encoded = SyncScheduleCodec.encode(schedule)
            assertTrue("\"upload_after_edit\":\"$word\"" in encoded, encoded)
            assertEquals(schedule, SyncScheduleCodec.decode(encoded))
        }
        val flipped = SyncSchedule(syncOnOpen = false, mobileData = false, onlyWhileCharging = true)
        assertEquals(flipped, SyncScheduleCodec.decode(SyncScheduleCodec.encode(flipped)))
    }

    @Test
    fun `a missing value is the default schedule`() {
        assertEquals(SyncSchedule(), SyncScheduleCodec.decode(null))
        assertTrue(SyncScheduleCodec.isValid(null))
    }

    @Test
    fun `a corrupt value falls back to the defaults without throwing`() {
        listOf("", "x", "[]", "1", "null", "{", "\"1h\"").forEach { raw ->
            assertEquals(SyncSchedule(), SyncScheduleCodec.decode(raw), raw)
            assertEquals(false, SyncScheduleCodec.isValid(raw), raw)
        }
    }

    @Test
    fun `a corrupt or missing field falls back to its default and keeps the others`() {
        val raw =
            """{"sync_on_open":"yes","background_check":"2h","upload_after_edit":"1m",""" +
                """"mobile_data":false}"""
        assertEquals(
            SyncSchedule(uploadAfterEdit = UploadAfterEdit.AfterOneMinute, mobileData = false),
            SyncScheduleCodec.decode(raw),
        )
        assertEquals(false, SyncScheduleCodec.isValid(raw))
        assertEquals(true, SyncScheduleCodec.isValid(SyncScheduleCodec.encode(SyncSchedule())))
    }
}
