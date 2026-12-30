package com.wineff.akonmoney.data.debuglog

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.data.DataLayer
import com.wineff.akonmoney.data.FakeCore
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.clockAt
import com.wineff.akonmoney.data.rates.RateSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowActivityManager.ApplicationExitInfoBuilder
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val CRASHED_AT = 1_798_000_000_000L
private const val WAIT_MILLIS = 5_000L
private const val POLL_MILLIS = 20L
private const val CHECKPOINT_FILE = "process-exits-checked"
private const val ANR_AT = CRASHED_AT + 60_000L
private const val SECRET = "Jollibee 2 x 195.00 card 4111"
private val SECRET_PARTS = listOf("Jollibee", "195", "4111", "card")

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ProcessStartTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val original: Thread.UncaughtExceptionHandler? = Thread.getDefaultUncaughtExceptionHandler()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @After
    fun restore() {
        Thread.setDefaultUncaughtExceptionHandler(original)
        scope.cancel()
    }

    private fun dataLayer() = DataLayer(
        context = context,
        scope = scope,
        rateSource = RateSource { _, _, _ -> error("unused") },
        dispatcher = Dispatchers.IO,
        clock = clockAt("2026-12-31T00:00:00Z"),
        databaseName = "process-start-test.db",
        syncConfiguration = null,
        openCore = { FakeCore(FakeStore()) },
    )

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + WAIT_MILLIS
        while (!condition() && System.currentTimeMillis() < deadline) Thread.sleep(POLL_MILLIS)
    }

    @Test
    fun `a process start records the last crash in the debug log and keeps its checkpoint out of backups`() {
        val manager = context.getSystemService(ActivityManager::class.java)
        shadowOf(manager).addApplicationExitInfo(
            ApplicationExitInfoBuilder
                .newBuilder()
                .setProcessName(context.packageName)
                .setReason(ApplicationExitInfo.REASON_CRASH)
                .setTimestamp(CRASHED_AT)
                .setProcessStateSummary("java.lang.NoSuchMethodError".encodeToByteArray())
                .build(),
        )
        val data = dataLayer()
        runBlocking { data.debugLog.setEnabled(true) }

        data.recordProcessExits()

        waitFor { runBlocking { data.debugLog.lines().first() }.any { it.contains("process_exit") } }
        val line = runBlocking { data.debugLog.lines().first() }.single { it.contains("process_exit") }
        assertTrue(
            line.contains("reason=\"crash\"") && line.contains("exception=\"java.lang.NoSuchMethodError\""),
            line,
        )
        waitFor { File(context.noBackupFilesDir, CHECKPOINT_FILE).exists() }
        assertEquals(CRASHED_AT.toString(), File(context.noBackupFilesDir, CHECKPOINT_FILE).readText())
        assertFalse(File(context.filesDir, CHECKPOINT_FILE).exists())
    }

    @Test
    fun `an exit's description never reaches the debug log`() {
        val shadow = shadowOf(context.getSystemService(ActivityManager::class.java))
        listOf(
            ApplicationExitInfo.REASON_CRASH to CRASHED_AT,
            ApplicationExitInfo.REASON_ANR to ANR_AT,
        ).forEach { (reason, timestamp) ->
            shadow.addApplicationExitInfo(
                ApplicationExitInfoBuilder
                    .newBuilder()
                    .setProcessName(context.packageName)
                    .setReason(reason)
                    .setTimestamp(timestamp)
                    .setDescription(SECRET)
                    .setProcessStateSummary("java.lang.IllegalStateException".encodeToByteArray())
                    .build(),
            )
        }
        val data = dataLayer()
        runBlocking { data.debugLog.setEnabled(true) }

        data.recordProcessExits()

        waitFor { runBlocking { data.debugLog.lines().first() }.count { it.contains("process_exit") } == 2 }
        val lines = runBlocking { data.debugLog.lines().first() }.filter { it.contains("process_exit") }
        assertEquals(2, lines.size, "$lines")
        assertEquals(
            listOf(
                "process_exit reason=\"crash\" at=\"2026-12-23 12:26:40.000\" status=0 " +
                    "exception=\"java.lang.IllegalStateException\"",
                "process_exit reason=\"anr\" at=\"2026-12-23 12:27:40.000\" status=0",
            ),
            lines.map { "process_exit" + it.substringAfter("process_exit") },
        )
        lines.forEach { line -> SECRET_PARTS.forEach { part -> assertFalse(line.contains(part), line) } }
    }

    @Test
    fun `the crash handler is installed once and hands every crash on to the one before it`() {
        var handedOn: Throwable? = null
        Thread.setDefaultUncaughtExceptionHandler { _, error -> handedOn = error }

        installCrashSummary(context)
        val installed = Thread.getDefaultUncaughtExceptionHandler()
        installCrashSummary(context)
        assertSame(installed, Thread.getDefaultUncaughtExceptionHandler())

        val crash = IllegalStateException("a note the user typed")
        Thread.getDefaultUncaughtExceptionHandler()?.uncaughtException(Thread.currentThread(), crash)
        assertSame(crash, handedOn)
    }
}
