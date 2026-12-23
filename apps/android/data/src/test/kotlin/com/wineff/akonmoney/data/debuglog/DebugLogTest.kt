package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.backup.DocumentStreams
import com.wineff.akonmoney.data.core.EventLog
import com.wineff.akonmoney.data.currency.CurrencyRepositoryImpl
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.data.tag.TagRepositoryImpl
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ffi.ErrorCode
import com.wineff.akonmoney.ffi.FfiException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.wineff.akonmoney.domain.error.ErrorCode as DomainErrorCode

private val CLOCK = Clock.fixed(Instant.parse("2026-11-15T06:23:01.123Z"), ZoneOffset.ofHours(8))

private const val HTTP_NOT_FOUND = 404
private const val SECRET_RATE_URL = "https://rates.invalid/secret answered HTTP 404"
private val RATE_DAY: LocalDate = LocalDate.parse("2026-11-13")

private class MemoryStreams : DocumentStreams {
    val written = mutableMapOf<String, ByteArrayOutputStream>()

    override fun openInput(uri: String): InputStream = error("not used")

    override fun openOutput(uri: String): OutputStream = ByteArrayOutputStream().also { written[uri] = it }
}

class DebugLogTest {
    private val dir: File = Files.createTempDirectory("debug-log").toFile()
    private val logFile = File(dir, "debug.log")
    private val flagFile = File(dir, "debug-log.enabled")

    private fun file(maxBytes: Long = 1_000_000, trimTo: Long = 500_000) =
        DebugLogFile(logFile, flagFile, CLOCK, maxBytes, trimTo)

    @Test
    fun `lines keep the old aligned format with a local stamp and no zone`() {
        val stamp = LocalDateTime.of(2026, 7, 9, 14, 23, 1, 123_000_000)
        assertEquals(
            "2026-07-09 14:23:01.123  INFO   expense    create_expense tag_count=2",
            DebugLogFormat.line(stamp, LogLevel.Info, "expense", "create_expense tag_count=2"),
        )
        assertEquals(
            "2026-07-09 14:23:01.123  ERROR  repository  error kind=validation",
            DebugLogFormat.line(stamp, LogLevel.Error, "repository", "error kind=validation"),
        )
    }

    @Test
    fun `services are tokens and messages stay on one bounded line`() {
        val stamp = LocalDateTime.of(2026, 7, 9, 14, 23, 1)
        val long = "x".repeat(3_000)
        val line = DebugLogFormat.line(stamp, LogLevel.Debug, "UI\nforged service name that is long", "event\r\n$long")
        assertEquals(1, line?.lines()?.size)
        assertTrue(line!!.contains("  DEBUG  ui_forged_service_name_t  event  x"))
        assertEquals(DebugLogFormat.MAX_MESSAGE_CHARS, line.substringAfter("t  ").length)
        assertEquals(null, DebugLogFormat.line(stamp, LogLevel.Info, "ui", "   "))
        assertTrue(DebugLogFormat.line(stamp, LogLevel.Info, " ", "x")!!.contains("  unknown    x"))
    }

    @Test
    fun `private fields are dropped and values are quoted like the old frontend log`() {
        val text =
            DebugLogFormat.event(
                "Screen Open",
                mapOf(
                    "screen" to "settings_general",
                    "tagCount" to 2,
                    "enabled" to true,
                    "missing" to null,
                    "amount" to 12_000,
                    "note" to "Jollibee",
                    "tag_name" to "Coffee",
                    "searchQuery" to "rent",
                    "main_amount_minor" to 5,
                    "file_uri" to "content://x",
                    "ratio" to Double.NaN,
                    "multi" to "a\nb",
                ),
            )
        assertEquals(
            "screen_open screen=\"settings_general\" tag_count=2 enabled=true missing=null " +
                "ratio=invalid_number multi=\"a b\"",
            text,
        )
        assertEquals("frontend_event", DebugLogFormat.event("  ", emptyMap()))
    }

    @Test
    fun `nothing is written while logging is off`() {
        val log = file()
        log.record(LogLevel.Info, "app", "app_start")
        assertFalse(logFile.exists())
        assertEquals(DebugLogInfo(false, 0, 0), log.info())
    }

    @Test
    fun `the marker file holds the on and off state across restarts`() {
        val log = file()
        log.setEnabled(true)
        assertTrue(flagFile.exists())
        log.record(LogLevel.Info, "app", "app_start")
        assertTrue(file().info().enabled)

        log.setEnabled(false)
        assertFalse(flagFile.exists())
        assertFalse(file().info().enabled)
        val lines = log.read().lines().filter { it.isNotBlank() }
        assertEquals(3, lines.size)
        assertTrue(lines[0].endsWith("  INFO   log        set_debug_logging enabled=true outcome=ok"))
        assertTrue(lines[0].startsWith("2026-11-15 14:23:01.123"))
        assertTrue(lines[1].endsWith("  INFO   app        app_start"))
        assertTrue(lines[2].endsWith("set_debug_logging enabled=false outcome=ok"))
    }

    @Test
    fun `info counts entries and bytes and clear empties the file`() {
        val log = file()
        log.setEnabled(true)
        log.record(LogLevel.Warn, "ui", "slow")
        val info = log.info()
        assertEquals(2, info.entries)
        assertEquals(logFile.length(), info.sizeBytes)
        log.clear()
        assertEquals(DebugLogInfo(true, 0, 0), log.info())
    }

    @Test
    fun `the file is capped and keeps the newest whole lines`() {
        val log = file(maxBytes = 2_000, trimTo = 1_000)
        log.setEnabled(true)
        repeat(100) { log.record(LogLevel.Info, "app", "event number=$it") }
        val text = log.read()
        assertTrue(logFile.length() <= 2_000)
        assertTrue(text.lines().first().startsWith("2026-11-15 "))
        assertTrue(text.trimEnd().endsWith("event number=99"))
        assertFalse(text.contains("event number=0\n"))
    }

    @Test
    fun `lines that cannot be written are counted and reported by the next write`() {
        val log = file()
        log.setEnabled(true)
        logFile.delete()
        logFile.mkdirs()
        log.record(LogLevel.Info, "expense", "create_expense")
        log.record(LogLevel.Info, "expense", "update_expense")
        logFile.delete()

        log.record(LogLevel.Info, "expense", "delete_expense")
        log.record(LogLevel.Info, "expense", "restore_expense")

        val lines = log.read().lines().filter { it.isNotBlank() }
        assertEquals(3, lines.size, lines.toString())
        assertEquals(1, lines.count { it.contains("debug_log_write_failed") }, lines.toString())
        assertTrue(lines[2].endsWith("  INFO   expense    restore_expense"), lines[2])
        val notice = "  WARN   log        debug_log_write_failed dropped=2 kind=\"FileNotFoundException\""
        assertTrue(lines[0].endsWith(notice), lines[0])
        assertTrue(lines[1].endsWith("  INFO   expense    delete_expense"), lines[1])
    }

    @Test
    fun `an unreadable log file is a storage error for readers, not a raw IOException`() = runTest {
        flagFile.writeText("1")
        logFile.mkdirs()
        val repository =
            DebugLogRepositoryImpl(file(), StandardTestDispatcher(testScheduler), MemoryStreams(), backgroundScope)

        assertFailsWith<DomainError.Storage> { repository.lines().first() }
        assertFailsWith<DomainError.Storage> { repository.info().first() }
    }

    @Test
    fun `a repository error logs its code and none of its values`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = DebugLogRepositoryImpl(file(), dispatcher, MemoryStreams(), backgroundScope)
        repository.setEnabled(true)
        val failing =
            object : FakeStore() {
                override fun deleteTag(id: Long) =
                    throw FfiException.Validation(ErrorCode.CsvUnknownRateSource(3, "secret-bank"), "line 3")
            }
        val runner = fakeRunner(failing, dispatcher, onError = repository::recordError)

        assertFailsWith<DomainError.Validation> { TagRepositoryImpl(runner).delete(7) }
        advanceUntilIdle()

        val last = repository.lines().first().last()
        assertTrue(last.endsWith("error kind=\"validation\" code=\"csv_unknown_rate_source\""), last)
        assertFalse(last.contains("secret-bank"), last)
    }

    @Test
    fun `a refused rate fetch logs its code and not its address`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val repository = DebugLogRepositoryImpl(file(), dispatcher, MemoryStreams(), backgroundScope)
        repository.setEnabled(true)
        val refused =
            RateSource { _, _, _ ->
                throw DomainError.Network(SECRET_RATE_URL, code = DomainErrorCode.RateServiceRefused(HTTP_NOT_FOUND))
            }
        val log = EventLog { level, service, event, fields -> repository.record(level, service, event, fields) }
        val currency = CurrencyRepositoryImpl(fakeRunner(FakeStore(), dispatcher, log = log), refused)

        currency.rateFor("USD", RATE_DAY)
        advanceUntilIdle()

        val last = repository.lines().first().last()
        assertTrue(last.contains("rate_fetch_failed") && last.contains("code=\"rate_service_refused\""), last)
        assertFalse(last.contains("secret"), last)
    }

    @Test
    fun `the repository records in the background, exports and reports repository errors`() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val streams = MemoryStreams()
        val repository = DebugLogRepositoryImpl(file(), dispatcher, streams, backgroundScope)
        repository.setEnabled(true)
        repository.record(LogLevel.Info, "ui", "screen_open", mapOf("screen" to "about", "note" to "secret"))
        advanceUntilIdle()
        assertEquals(2, repository.info().first().entries)
        assertTrue(repository.lines().first().last().endsWith("screen_open screen=\"about\""))

        repository.export(FileLocation.Document("content://log"))
        assertEquals(logFile.readText(), streams.written.getValue("content://log").toString(Charsets.UTF_8))

        val failing =
            object : FakeStore() {
                override fun deleteTag(id: Long) =
                    throw FfiException.Validation(ErrorCode.TagNameTaken, "tag 7 \"Coffee\" in use")
            }
        val runner = fakeRunner(failing, dispatcher, onError = repository::recordError)
        assertFailsWith<DomainError.Validation> { TagRepositoryImpl(runner).delete(7) }
        advanceUntilIdle()
        val last = repository.lines().first().last()
        assertTrue(last.contains("  ERROR  repository  error kind=\"validation\""), last)
        assertFalse(last.contains("Coffee"))

        repository.clear()
        assertEquals(0, repository.info().first().entries)
    }
}
