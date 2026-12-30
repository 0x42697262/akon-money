package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

internal class ProcessExitLog(
    private val source: ProcessExitSource,
    private val checkpoint: File,
    private val log: DebugLogRepository,
    private val isEnabled: () -> Boolean,
    private val zone: () -> ZoneId,
) {
    fun recordSinceLastCheck() {
        if (!isEnabled()) return
        val since = lastChecked()
        val exits = source.exits().filter { it.timestampMillis > since }.sortedBy { it.timestampMillis }
        exits.forEach(::record)
        exits.lastOrNull()?.let { save(it.timestampMillis) }
    }

    private fun record(exit: ProcessExit) {
        val fields = linkedMapOf<String, Any?>(REASON_FIELD to exit.reason.logName, AT_FIELD to stamp(exit))
        if (exit.reason == ProcessExitReason.CrashNative) {
            fields[SIGNAL_FIELD] = exit.status
        } else {
            fields[STATUS_FIELD] = exit.status
        }
        if (exit.reason == ProcessExitReason.Crash) {
            CrashSummary.decode(exit.summary).zip(CLASS_FIELDS).forEach { (className, field) ->
                fields[field] = className
            }
        }
        log.record(LogLevel.Error, SERVICE, EVENT, fields)
    }

    private fun stamp(exit: ProcessExit): String =
        DebugLogFormat.stamp(LocalDateTime.ofInstant(Instant.ofEpochMilli(exit.timestampMillis), zone()))

    private fun lastChecked(): Long = try {
        if (checkpoint.exists()) checkpoint.readText().trim().toLongOrNull() ?: NEVER else NEVER
    } catch (_: IOException) {
        NEVER
    }

    private fun save(timestampMillis: Long) {
        try {
            checkpoint.parentFile?.mkdirs()
            checkpoint.writeText(timestampMillis.toString())
        } catch (_: IOException) {
            return
        }
    }

    private companion object {
        const val NEVER = Long.MIN_VALUE
        const val SERVICE = "app"
        const val EVENT = "process_exit"
        const val REASON_FIELD = "reason"
        const val AT_FIELD = "at"
        const val STATUS_FIELD = "status"
        const val SIGNAL_FIELD = "signal"
        val CLASS_FIELDS = listOf("exception", "root_cause")
    }
}
