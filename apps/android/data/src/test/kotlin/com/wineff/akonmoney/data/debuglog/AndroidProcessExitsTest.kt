package com.wineff.akonmoney.data.debuglog

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val CRASH_AT = 1_000L
private const val NATIVE_AT = 2_000L
private const val ANR_AT = 3_000L
private const val LOW_MEMORY_AT = 4_000L
private const val USER_AT = 5_000L
private const val SIGSEGV = 11
private const val CRASH_STATUS = 1

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class AndroidProcessExitsTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = context.getSystemService(ActivityManager::class.java)

    private fun add(reason: Int, timestamp: Long, status: Int = 0, summary: ByteArray? = null) {
        val builder =
            ApplicationExitInfoBuilder
                .newBuilder()
                .setProcessName(context.packageName)
                .setReason(reason)
                .setTimestamp(timestamp)
                .setStatus(status)
        if (summary != null) builder.setProcessStateSummary(summary)
        shadowOf(manager).addApplicationExitInfo(builder.build())
    }

    @Test
    fun `crashes, native crashes and ANRs are read with their time, status and summary, and other exits are not`() {
        add(ApplicationExitInfo.REASON_CRASH, CRASH_AT, CRASH_STATUS, "java.lang.NoSuchMethodError".encodeToByteArray())
        add(ApplicationExitInfo.REASON_CRASH_NATIVE, NATIVE_AT, SIGSEGV)
        add(ApplicationExitInfo.REASON_ANR, ANR_AT)
        add(ApplicationExitInfo.REASON_LOW_MEMORY, LOW_MEMORY_AT)
        add(ApplicationExitInfo.REASON_USER_REQUESTED, USER_AT)

        val exits = AndroidProcessExits(context).exits().sortedBy { it.timestampMillis }

        assertEquals(
            listOf(
                ProcessExitReason.Crash to CRASH_AT,
                ProcessExitReason.CrashNative to NATIVE_AT,
                ProcessExitReason.Anr to ANR_AT,
            ),
            exits.map { it.reason to it.timestampMillis },
        )
        assertEquals(listOf(CRASH_STATUS, SIGSEGV, 0), exits.map { it.status })
        assertEquals("java.lang.NoSuchMethodError", exits.first().summary?.decodeToString())
        assertNull(exits[1].summary)
    }

    @Test
    fun `no exits means no events`() {
        assertEquals(emptyList(), AndroidProcessExits(context).exits())
    }
}
