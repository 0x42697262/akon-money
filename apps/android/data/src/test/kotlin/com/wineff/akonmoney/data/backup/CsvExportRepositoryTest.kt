package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.MANILA
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportFilter
import com.wineff.akonmoney.domain.model.CsvExportRequest
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvPresets
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.ffi.CsvColumnConfigOut
import com.wineff.akonmoney.ffi.CsvColumnKeyInput
import com.wineff.akonmoney.ffi.CsvExportFilterInput
import com.wineff.akonmoney.ffi.CsvExportSummaryOut
import com.wineff.akonmoney.ffi.CsvSeparatorInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val BYTES = "date\r\n2026/11/01\r\n".toByteArray()

private class FilterRecordingStore : FakeStore() {
    val calls = mutableListOf<Triple<CsvExportFilterInput, CsvSeparatorInput, String>>()
    val columns = mutableListOf<List<CsvColumnConfigOut>>()

    override fun exportCsvFiltered(
        columns: List<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zoneId: String,
    ): ByteArray {
        this.columns += columns
        calls += Triple(filter, separator, zoneId)
        return BYTES
    }

    override fun csvExportSummary(
        columns: List<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zoneId: String,
    ): CsvExportSummaryOut {
        calls += Triple(filter, separator, zoneId)
        return CsvExportSummaryOut("date\n2026/11/01", 1uL, 21uL, listOf("PHP", "USD"))
    }
}

private class MemoryStreams : DocumentStreams {
    val written = mutableMapOf<String, ByteArray>()

    override fun openInput(uri: String): InputStream = throw UnsupportedOperationException(uri)

    override fun openOutput(uri: String): OutputStream = object : java.io.ByteArrayOutputStream() {
        override fun close() {
            written[uri] = toByteArray()
        }
    }
}

class CsvExportRepositoryTest {
    private val request =
        CsvExportRequest(
            columns =
            listOf(
                CsvColumn(CsvColumnKey.SpentAt, "date", spentAtDateOnly = true),
                CsvColumn(CsvColumnKey.MainAmountMinor, "", mainAmountDivided = true),
            ),
            filter =
            CsvExportFilter(
                from = LocalDate.of(2026, 11, 1),
                to = LocalDate.of(2026, 11, 30),
                includeTagIds = listOf(3, 7),
                excludeTagIds = listOf(9),
                currencyCode = "USD",
            ),
            separator = CsvSeparator.Semicolon,
        )
    private val expectedFilter = CsvExportFilterInput("2026-11-01", "2026-11-30", listOf(3, 7), listOf(9), "USD")

    @Test
    fun `the summary and the saved file pass the filter separator and device zone to the core`() = runTest {
        val store = FilterRecordingStore()
        val streams = MemoryStreams()
        val dir = Files.createTempDirectory("csv-export").toFile()
        val repository =
            CsvExportRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)), streams, dir) { it.name }

        val summary = repository.summary(request)
        val written = repository.export(request, FileLocation.Document("content://out"))

        assertEquals(CsvExportSummary("date\n2026/11/01", 1, 21, listOf("PHP", "USD")), summary)
        assertEquals(BYTES.size, written)
        assertEquals(BYTES.toList(), streams.written.getValue("content://out").toList())
        assertEquals(List(2) { Triple(expectedFilter, CsvSeparatorInput.SEMICOLON, MANILA.id) }, store.calls)
        assertEquals(
            listOf(
                CsvColumnConfigOut(CsvColumnKeyInput.SPENT_AT, "date", false, false, true, false),
                CsvColumnConfigOut(CsvColumnKeyInput.MAIN_AMOUNT_MINOR, "", false, false, false, true),
            ),
            store.columns.single(),
        )
        dir.deleteRecursively()
    }

    @Test
    fun `sharing writes one file in the share folder and deletes the stale ones`() = runTest {
        val store = FilterRecordingStore()
        val dir = Files.createTempDirectory("csv-share").toFile()
        val stale = File(dir, "akon-money-2026-10-01.csv").apply { writeText("old") }
        val repository =
            CsvExportRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)), MemoryStreams(), dir) {
                "content://share/" + it.name
            }

        val uri = repository.share(request, "../akon-money-2026-11-15.csv")

        assertEquals("content://share/akon-money-2026-11-15.csv", uri)
        assertEquals(listOf("akon-money-2026-11-15.csv"), dir.list()?.toList())
        assertEquals(BYTES.toList(), File(dir, "akon-money-2026-11-15.csv").readBytes().toList())
        assertEquals(false, stale.exists())
        dir.deleteRecursively()
    }

    @Test
    fun `saving and deleting a preset read the stored value in the same write and keep a newer app's preset`() =
        runTest {
            val store = FilterRecordingStore()
            val future = """{"version":2,"name":"Future"}"""
            store.putAppState(PreferenceKeys.CSV_PRESETS, "[$future]")
            val dir = Files.createTempDirectory("csv-presets").toFile()
            val repository =
                CsvExportRepositoryImpl(
                    fakeRunner(store, StandardTestDispatcher(testScheduler)),
                    MemoryStreams(),
                    dir,
                ) {
                    it.name
                }
            val taxes = CsvPreset("Taxes", CsvPresets.layout(CsvBuiltInPreset.MainCurrencyOnly))

            repository.savePreset(taxes)
            assertEquals(listOf(taxes), repository.presets().first())
            repository.deletePreset("Taxes")

            assertEquals("[$future]", store.listAppState().single { it.key == PreferenceKeys.CSV_PRESETS }.value)
            dir.deleteRecursively()
        }

    @Test
    fun `clearing shares empties the share folder`() = runTest {
        val dir = Files.createTempDirectory("csv-clear").toFile()
        File(dir, "akon-money-2026-10-01.csv").writeText("old")
        val repository =
            CsvExportRepositoryImpl(
                fakeRunner(FilterRecordingStore(), StandardTestDispatcher(testScheduler)),
                MemoryStreams(),
                dir,
            ) {
                it.name
            }

        repository.clearShares()

        assertEquals(emptyList(), dir.list()?.toList())
        dir.deleteRecursively()
    }
}
