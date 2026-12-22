package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.MANILA
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.ffi.CsvColumnConfigOut
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

private class ZoneRecordingCsvStore : FakeStore() {
    val zones = mutableListOf<String>()

    override fun exportCsv(columns: List<CsvColumnConfigOut>, zoneId: String): ByteArray {
        zones += zoneId
        return byteArrayOf(1)
    }
}

private object NoStreams : DocumentStreams {
    override fun openInput(uri: String): InputStream = throw UnsupportedOperationException(uri)

    override fun openOutput(uri: String): OutputStream = throw UnsupportedOperationException(uri)
}

class CsvExportZoneTest {
    @Test
    fun `a csv export reads dates in the device zone`() = runTest {
        val store = ZoneRecordingCsvStore()
        val tempDir = Files.createTempDirectory("csv-zone").toFile()
        val backup = BackupRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)), NoStreams, tempDir)

        backup.exportCsv(listOf(CsvColumn(CsvColumnKey.SpentAt, "spent_at", spentAtDateOnly = true)))

        assertEquals(listOf(MANILA.id), store.zones)
        tempDir.delete()
    }
}
