package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.LogLevel
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.time.Clock
import java.time.LocalDateTime
import java.util.concurrent.atomic.AtomicBoolean

internal class DebugLogFile(
    private val log: File,
    private val flag: File,
    private val clock: Clock,
    private val maxBytes: Long,
    private val trimToBytes: Long,
) {
    private val enabled = AtomicBoolean(flag.exists())
    private val lock = Any()
    private var droppedLines = 0
    private var lastFailure: String? = null

    val isEnabled: Boolean get() = enabled.get()

    fun setEnabled(on: Boolean) = synchronized(lock) {
        if (on) {
            flag.parentFile?.mkdirs()
            flag.writeText(FLAG_CONTENT)
            enabled.set(true)
            write(LogLevel.Info, SERVICE, ENABLED_MESSAGE)
        } else {
            if (enabled.get()) write(LogLevel.Info, SERVICE, DISABLED_MESSAGE)
            if (flag.exists() && !flag.delete()) throw IOException(FLAG_REMOVE_FAILED)
            enabled.set(false)
        }
    }

    fun record(level: LogLevel, service: String, message: String) = synchronized(lock) {
        if (enabled.get()) write(level, service, message)
    }

    fun clear() = synchronized(lock) {
        log.parentFile?.mkdirs()
        log.writeText("")
    }

    fun read(): String = synchronized(lock) { if (log.exists()) log.readText() else "" }

    fun info(): DebugLogInfo = synchronized(lock) {
        val entries = if (log.exists()) log.useLines { lines -> lines.count { it.isNotBlank() } } else 0
        DebugLogInfo(enabled = enabled.get(), sizeBytes = if (log.exists()) log.length() else 0, entries = entries)
    }

    private fun write(level: LogLevel, service: String, message: String) {
        val now = LocalDateTime.now(clock)
        val line = DebugLogFormat.line(now, level, service, message) ?: return
        try {
            log.parentFile?.mkdirs()
            log.appendText(droppedNotice(now) + line + NEWLINE)
            droppedLines = 0
            lastFailure = null
            if (log.length() > maxBytes) trim()
        } catch (error: IOException) {
            droppedLines += 1
            lastFailure = error.javaClass.simpleName
        }
    }

    private fun droppedNotice(now: LocalDateTime): String {
        if (droppedLines == 0) return ""
        val event =
            DebugLogFormat.event(
                WRITE_FAILED_EVENT,
                mapOf(DROPPED_FIELD to droppedLines, KIND_FIELD to lastFailure),
            )
        return DebugLogFormat.line(now, LogLevel.Warn, SERVICE, event)?.plus(NEWLINE).orEmpty()
    }

    private fun trim() {
        val bytes =
            RandomAccessFile(log, READ_MODE).use { file ->
                val keep = minOf(trimToBytes, file.length())
                file.seek(file.length() - keep)
                ByteArray(keep.toInt()).also(file::readFully)
            }
        val firstBreak = bytes.indexOf(NEWLINE_BYTE)
        val start = if (firstBreak >= 0) firstBreak + 1 else bytes.size
        log.writeBytes(bytes.copyOfRange(start, bytes.size))
    }

    private companion object {
        const val SERVICE = "log"
        const val ENABLED_MESSAGE = "set_debug_logging enabled=true outcome=ok"
        const val DISABLED_MESSAGE = "set_debug_logging enabled=false outcome=ok"
        const val FLAG_CONTENT = "1"
        const val FLAG_REMOVE_FAILED = "cannot remove the debug log flag"
        const val WRITE_FAILED_EVENT = "debug_log_write_failed"
        const val DROPPED_FIELD = "dropped"
        const val KIND_FIELD = "kind"
        const val NEWLINE = "\n"
        const val NEWLINE_BYTE = '\n'.code.toByte()
        const val READ_MODE = "r"
    }
}
