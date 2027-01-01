package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.ffi.CsvColumnConfigOut
import com.wineff.akonmoney.ffi.CsvColumnKeyInput
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

private class EveryColumnCsvStore : FakeStore() {
    val exported = mutableListOf<CsvColumnKeyInput>()

    override fun defaultCsvColumns(): List<CsvColumnConfigOut> = CsvColumnKeyInput.entries.map { key ->
        CsvColumnConfigOut(
            key = key,
            header = key.name,
            tagsAsIds = false,
            amountMinorDivided = false,
            spentAtDateOnly = false,
            mainAmountDivided = false,
        )
    }

    override fun exportCsv(columns: List<CsvColumnConfigOut>, zoneId: String): ByteArray {
        exported += columns.map { it.key }
        return byteArrayOf(1)
    }
}

private object NoDocumentStreams : DocumentStreams {
    override fun openInput(uri: String): InputStream = throw UnsupportedOperationException(uri)

    override fun openOutput(uri: String): OutputStream = throw UnsupportedOperationException(uri)
}

class CsvColumnKeysTest {
    @Test
    fun `every csv column the store offers reaches the picker and goes back to the store unchanged`() = runTest {
        val store = EveryColumnCsvStore()
        val tempDir = Files.createTempDirectory("csv-keys").toFile()
        val backup =
            BackupRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)), NoDocumentStreams, tempDir)

        backup.exportCsv(backup.defaultCsvColumns())

        assertEquals(CsvColumnKeyInput.entries.toList(), store.exported.toList())
        tempDir.delete()
    }
}
