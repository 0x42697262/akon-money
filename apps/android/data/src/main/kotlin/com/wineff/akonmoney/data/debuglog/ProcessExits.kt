package com.wineff.akonmoney.data.debuglog

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi

internal enum class ProcessExitReason(val logName: String) {
    Crash("crash"),
    CrashNative("crash_native"),
    Anr("anr"),
}

internal class ProcessExit(
    val reason: ProcessExitReason,
    val timestampMillis: Long,
    val status: Int,
    val summary: ByteArray?,
)

internal fun interface ProcessExitSource {
    fun exits(): List<ProcessExit>
}

internal class AndroidProcessExits(context: Context) : ProcessExitSource {
    private val appContext: Context = context.applicationContext

    override fun exits(): List<ProcessExit> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) historical() else emptyList()

    fun keepSummary(summary: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            appContext.getSystemService(ActivityManager::class.java)?.setProcessStateSummary(summary)
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun historical(): List<ProcessExit> {
        val manager = appContext.getSystemService(ActivityManager::class.java) ?: return emptyList()
        return manager
            .getHistoricalProcessExitReasons(appContext.packageName, ALL_PROCESSES, ALL_EXITS)
            .mapNotNull { info ->
                reasonOf(info.reason)?.let { ProcessExit(it, info.timestamp, info.status, info.processStateSummary) }
            }
    }

    private fun reasonOf(reason: Int): ProcessExitReason? = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> ProcessExitReason.Crash
        ApplicationExitInfo.REASON_CRASH_NATIVE -> ProcessExitReason.CrashNative
        ApplicationExitInfo.REASON_ANR -> ProcessExitReason.Anr
        else -> null
    }

    private companion object {
        const val ALL_PROCESSES = 0
        const val ALL_EXITS = 0
    }
}

internal object CrashSummary {
    const val MAX_BYTES = 128
    private const val SEPARATOR = " "
    private const val MAX_CAUSES = 16
    private const val MAX_CLASSES = 2
    private val classChars = Regex("[^A-Za-z0-9_.$]")
    private val className = Regex("[A-Za-z_$][A-Za-z0-9_.$]*")

    fun encode(error: Throwable): ByteArray {
        val names = listOf(error, rootCause(error)).distinct().map { classChars.replace(it.javaClass.name, "_") }
        val joined = names.joinToString(SEPARATOR)
        val text = if (joined.length <= MAX_BYTES) joined else names.first().take(MAX_BYTES)
        return text.encodeToByteArray()
    }

    fun decode(summary: ByteArray?): List<String> {
        val text = summary?.takeIf { it.size <= MAX_BYTES }?.decodeToString() ?: return emptyList()
        val names = text.split(SEPARATOR)
        return if (names.size <= MAX_CLASSES && names.all(className::matches)) names else emptyList()
    }

    fun handler(previous: Thread.UncaughtExceptionHandler?, setSummary: (ByteArray) -> Unit): CrashSummaryHandler =
        CrashSummaryHandler(previous, setSummary)

    private fun rootCause(error: Throwable): Throwable {
        var current = error
        repeat(MAX_CAUSES) {
            val cause = current.cause
            if (cause == null || cause === current) return current
            current = cause
        }
        return current
    }
}

class CrashSummaryHandler internal constructor(
    private val previous: Thread.UncaughtExceptionHandler?,
    private val setSummary: (ByteArray) -> Unit,
) : Thread.UncaughtExceptionHandler {
    override fun uncaughtException(thread: Thread, error: Throwable) {
        runCatching { setSummary(CrashSummary.encode(error)) }
        previous?.uncaughtException(thread, error)
    }
}

fun installCrashSummary(context: Context) {
    val current = Thread.getDefaultUncaughtExceptionHandler()
    if (current is CrashSummaryHandler) return
    Thread.setDefaultUncaughtExceptionHandler(CrashSummary.handler(current, AndroidProcessExits(context)::keepSummary))
}
