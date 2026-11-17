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

    val isEnabled: Boolean get() = enabled.get()

    fun setEnabled(on: Boolean) = synchronized(lock) {
        if (on) {
            flag.parentFile?.mkdirs()
            flag.writeText(FLAG_CONTENT)
            enabled.set(true)
            write(LogLevel.Info, SERVICE, ENABLED_MESSAGE)
        } else {
            if (enabled.get()) write(LogLevel.Info, SERVICE, DISABLED_MESSAGE)
            if (flag.exists() && !flag.delete()) throw IOException("cannot remove ${flag.name}")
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
        val line = DebugLogFormat.line(LocalDateTime.now(clock), level, service, message) ?: return
        try {
            log.parentFile?.mkdirs()
            log.appendText(line + NEWLINE)
            if (log.length() > maxBytes) trim()
        } catch (ignored: IOException) {
            Unit
        }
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
        const val NEWLINE = "\n"
        const val NEWLINE_BYTE = '\n'.code.toByte()
        const val READ_MODE = "r"
    }
}
