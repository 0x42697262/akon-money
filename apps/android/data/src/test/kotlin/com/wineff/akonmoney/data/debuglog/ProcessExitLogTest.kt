package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private val ZONE: ZoneId = ZoneOffset.ofHours(9)
private val FIRST = Instant.parse("2026-12-30T18:20:38.524Z").toEpochMilli()
private val SECOND = Instant.parse("2026-12-30T18:25:38.000Z").toEpochMilli()
private val THIRD = Instant.parse("2026-12-30T18:26:34.040Z").toEpochMilli()
private const val SIGSEGV = 11
private const val SECRET = "Jollibee 2 x 195.00 card 4111"

private class RecordingLog : DebugLogRepository {
    val lines = mutableListOf<String>()
    val levels = mutableListOf<LogLevel>()
    val fields = mutableListOf<Map<String, Any?>>()

    override fun info(): Flow<DebugLogInfo> = emptyFlow()

    override fun lines(): Flow<List<String>> = emptyFlow()

    override suspend fun setEnabled(enabled: Boolean) = Unit

    override suspend fun clear() = Unit

    override suspend fun export(target: FileLocation) = Unit

    override fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>) {
        levels += level
        this.fields += fields
        lines += "$service ${DebugLogFormat.event(event, fields)}"
    }
}

private class FakeExits(var exits: List<ProcessExit>) : ProcessExitSource {
    var reads = 0

    override fun exits(): List<ProcessExit> {
        reads++
        return exits
    }
}

class ProcessExitLogTest {
    private val dir: File = Files.createTempDirectory("process-exits").toFile()
    private val checkpoint = File(dir, "process-exits-checked")
    private val log = RecordingLog()
    private var enabled = true

    private fun recorder(source: ProcessExitSource) =
        ProcessExitLog(source, checkpoint, log, isEnabled = { enabled }, zone = { ZONE })

    private val javaCrash =
        ProcessExit(
            ProcessExitReason.Crash,
            FIRST,
            status = 0,
            summary = "java.lang.NoSuchMethodError java.lang.ClassNotFoundException".encodeToByteArray(),
        )
    private val nativeCrash = ProcessExit(ProcessExitReason.CrashNative, SECOND, status = SIGSEGV, summary = null)
    private val anr = ProcessExit(ProcessExitReason.Anr, THIRD, status = 0, summary = null)

    @Test
    fun `each crash, native crash and ANR since the last check is one event, oldest first`() {
        recorder(FakeExits(listOf(anr, javaCrash, nativeCrash))).recordSinceLastCheck()

        assertEquals(
            listOf(
                "app process_exit reason=\"crash\" at=\"2026-12-31 03:20:38.524\" status=0 " +
                    "exception=\"java.lang.NoSuchMethodError\" root_cause=\"java.lang.ClassNotFoundException\"",
                "app process_exit reason=\"crash_native\" at=\"2026-12-31 03:25:38.000\" signal=11",
                "app process_exit reason=\"anr\" at=\"2026-12-31 03:26:34.040\" status=0",
            ),
            log.lines,
        )
        assertEquals(List(3) { LogLevel.Error }, log.levels)
    }

    @Test
    fun `an event carries only the reason, the time, the status or signal and the class names`() {
        recorder(FakeExits(listOf(javaCrash, nativeCrash, anr))).recordSinceLastCheck()

        assertEquals(
            listOf(
                listOf("reason", "at", "status", "exception", "root_cause"),
                listOf("reason", "at", "signal"),
                listOf("reason", "at", "status"),
            ),
            log.fields.map { it.keys.toList() },
        )
    }

    @Test
    fun `a second start records only the exits that happened after the first check`() {
        val source = FakeExits(listOf(javaCrash))
        recorder(source).recordSinceLastCheck()
        recorder(source).recordSinceLastCheck()
        assertEquals(1, log.lines.size)

        source.exits = listOf(javaCrash, nativeCrash)
        recorder(source).recordSinceLastCheck()
        assertEquals(2, log.lines.size)
        assertTrue(log.lines.last().contains("crash_native"))
    }

    @Test
    fun `with the debug log off nothing is read or recorded, and the next start with it on records the exits`() {
        val source = FakeExits(listOf(javaCrash, nativeCrash))
        enabled = false
        recorder(source).recordSinceLastCheck()
        assertEquals(0, source.reads)
        assertEquals(emptyList(), log.lines)
        assertFalse(checkpoint.exists())

        enabled = true
        recorder(source).recordSinceLastCheck()
        assertEquals(2, log.lines.size)
    }

    @Test
    fun `the checkpoint is the newest recorded exit's time, in its own file`() {
        recorder(FakeExits(listOf(nativeCrash, javaCrash))).recordSinceLastCheck()
        assertEquals(SECOND.toString(), checkpoint.readText())
    }

    @Test
    fun `an unreadable checkpoint records every exit the system still has`() {
        checkpoint.writeText("not a number")
        recorder(FakeExits(listOf(javaCrash))).recordSinceLastCheck()
        assertEquals(1, log.lines.size)
    }

    @Test
    fun `a summary that is not a class name never reaches the log`() {
        val forged =
            ProcessExit(ProcessExitReason.Crash, FIRST, status = 0, summary = "$SECRET\nnote=x".encodeToByteArray())
        recorder(FakeExits(listOf(forged))).recordSinceLastCheck()
        val line = log.lines.single()
        assertFalse(line.contains("Jollibee") || line.contains("4111") || line.contains("195"), line)
        assertFalse(line.contains("exception"), line)
    }

    @Test
    fun `the crash handler leaves only the exception class names and still hands the crash on`() {
        val summaries = mutableListOf<ByteArray>()
        var handedOn: Throwable? = null
        val handler =
            CrashSummary.handler(Thread.UncaughtExceptionHandler { _, error -> handedOn = error }) { summaries += it }
        val crash = RuntimeException(SECRET, IllegalStateException(SECRET, NoSuchMethodError(SECRET)))

        handler.uncaughtException(Thread.currentThread(), crash)

        assertEquals("java.lang.RuntimeException java.lang.NoSuchMethodError", summaries.single().decodeToString())
        assertSame(crash, handedOn)
    }

    @Test
    fun `a crash without a cause records its own class once, and a failing summary still hands the crash on`() {
        assertEquals("java.lang.OutOfMemoryError", CrashSummary.encode(OutOfMemoryError(SECRET)).decodeToString())

        var handedOn: Throwable? = null
        val handler =
            CrashSummary.handler(Thread.UncaughtExceptionHandler { _, error -> handedOn = error }) {
                throw IllegalStateException("binder died")
            }
        val crash = IllegalArgumentException(SECRET)
        handler.uncaughtException(Thread.currentThread(), crash)
        assertSame(crash, handedOn)
    }

    @Test
    fun `a summary fits the system's limit`() {
        val long = object : RuntimeException() {}
        val encoded = CrashSummary.encode(IllegalStateException(long))
        assertTrue(encoded.size <= CrashSummary.MAX_BYTES)
    }
}
