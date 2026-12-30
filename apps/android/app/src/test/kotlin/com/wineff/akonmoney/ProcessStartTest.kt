package com.wineff.akonmoney

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.data.DebugLogConstants
import com.wineff.akonmoney.data.debuglog.CrashSummaryHandler
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val CRASHED_AT = 1_798_000_000_000L
private const val SIGSEGV = 11
private const val WAIT_MILLIS = 5_000L
private const val POLL_MILLIS = 20L

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35])
class ProcessStartTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the application installs the crash handler before any screen`() {
        assertIs<CrashSummaryHandler>(Thread.getDefaultUncaughtExceptionHandler())
    }

    @Test
    fun `building the app's container records the exits since the last start when the debug log is on`() {
        shadowOf(context.getSystemService(ActivityManager::class.java)).addApplicationExitInfo(
            ApplicationExitInfoBuilder
                .newBuilder()
                .setProcessName(context.packageName)
                .setReason(ApplicationExitInfo.REASON_CRASH_NATIVE)
                .setTimestamp(CRASHED_AT)
                .setStatus(SIGSEGV)
                .build(),
        )
        File(context.filesDir, DebugLogConstants.FLAG_FILE_NAME).writeText("1")

        val container = DataAppContainer(context, syncConfiguration = null)

        val deadline = System.currentTimeMillis() + WAIT_MILLIS
        var lines = emptyList<String>()
        while (lines.none { it.contains("process_exit") } && System.currentTimeMillis() < deadline) {
            Thread.sleep(POLL_MILLIS)
            lines = runBlocking { container.debugLog.lines().first() }
        }
        assertTrue(
            lines.any {
                it.contains("process_exit reason=\"crash_native\"") && it.contains("signal=11")
            },
            "$lines",
        )
    }
}
