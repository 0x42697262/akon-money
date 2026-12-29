package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.PreferencesRepositoryImpl
import com.wineff.akonmoney.domain.sync.SyncSchedule
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MALFORMED_EVENT = "stored_value_malformed"
private const val MARKER = "zebra-marker"
private const val CORRUPT = """{"background_check":"$MARKER"}"""

class SyncScheduleAuditTest {
    @Test
    fun `a corrupt sync schedule is logged by its key only and still reads as the defaults`() = runTest {
        val store = FakeStore().apply { appState[PreferenceKeys.SYNC_SCHEDULE] = CORRUPT }
        val log = RecordingLog()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), log = log))

        repository.preferences().first()
        repository.preferences().first()

        val logged = log.named(MALFORMED_EVENT)
        assertEquals(listOf<Any?>(PreferenceKeys.SYNC_SCHEDULE), logged.map { it.fields["key"] })
        assertTrue(logged.all { it.fields.keys == setOf("key") })
        assertTrue(log.events.none { event -> MARKER in event.toString() })
        assertEquals(CORRUPT, store.appState[PreferenceKeys.SYNC_SCHEDULE])
        assertEquals(SyncSchedule(), SyncScheduleCodec.decode(store.appState[PreferenceKeys.SYNC_SCHEDULE]))
    }

    @Test
    fun `broken schedule shapes are malformed and a saved schedule is not`() {
        val broken =
            listOf(
                "{not json",
                "[]",
                """{"sync_on_open":"yes","background_check":"1h","upload_after_edit":"10s","mobile_data":true,"only_while_charging":false}""",
                """{"sync_on_open":true,"background_check":"1h","upload_after_edit":"10s","mobile_data":true}""",
            )
        broken.forEach { value ->
            assertEquals(
                setOf(PreferenceKeys.SYNC_SCHEDULE),
                PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.SYNC_SCHEDULE to value)),
            )
        }
        val saved = mapOf(PreferenceKeys.SYNC_SCHEDULE to SyncScheduleCodec.encode(SyncSchedule()))
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(saved))
    }
}
