package com.wineff.akonmoney.data.backup

import android.content.ContentResolver
import android.net.Uri
import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.data.DataLogEvents
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvImportResult
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ffi.CsvColumnConfigOut
import com.wineff.akonmoney.ffi.CsvColumnKeyInput
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.io.OutputStream

internal interface DocumentStreams {
    fun openInput(uri: String): InputStream

    fun openOutput(uri: String): OutputStream
}

internal class ContentResolverStreams(private val resolver: ContentResolver) : DocumentStreams {
    override fun openInput(uri: String): InputStream =
        resolver.openInputStream(Uri.parse(uri)) ?: throw FileNotFoundException(uri)

    override fun openOutput(uri: String): OutputStream =
        resolver.openOutputStream(Uri.parse(uri), DataConstants.OUTPUT_MODE_TRUNCATE)
            ?: throw FileNotFoundException(uri)
}

internal class BackupRepositoryImpl(
    private val runner: CoreRunner,
    private val streams: DocumentStreams,
    private val tempDir: File,
) : BackupRepository {
    override fun stats(): Flow<DbStats> = runner.observe { store.dbStats().toDomain(store.schemaVersion()) }

    override suspend fun validate(source: FileLocation): BackupSummary =
        withLocalCopy(source, DataConstants.TEMP_DB_SUFFIX) { path ->
            runner.call {
                core.validateBackup(path)
            }.let { BackupSummary(it.expenseCount, it.tagCount, it.schemaVersion) }
        }

    override suspend fun restore(source: FileLocation) = withLocalCopy(source, DataConstants.TEMP_DB_SUFFIX) { path ->
        runner.call { core.validateBackup(path) }
        val outcome = runner.write { store.restoreDb(path) }
        if (outcome.repairedDates > 0) {
            runner.log.record(
                LogLevel.Info,
                DataLogEvents.STORE_SERVICE,
                DataLogEvents.RESTORE_DATES_REPAIRED,
                mapOf(DataLogEvents.COUNT_FIELD to outcome.repairedDates),
            )
        }
    }

    override suspend fun snapshot(target: FileLocation): Long = when (target) {
        is FileLocation.Path -> runner.call { store.snapshotDb(target.path) }

        is FileLocation.Document -> {
            val temp = runner.io { tempFile(DataConstants.TEMP_DB_SUFFIX) }
            try {
                val size = runner.call { store.snapshotDb(temp.path) }
                runner.io { temp.inputStream().use { input -> streams.openOutput(target.uri).use(input::copyTo) } }
                size
            } finally {
                runner.cleanup { deleteWithSideFiles(temp) }
            }
        }
    }

    override suspend fun defaultCsvColumns(): List<CsvColumn> = runner.call {
        store.defaultCsvColumns().map { it.toDomain() }
    }

    override suspend fun exportCsv(columns: List<CsvColumn>): ByteArray =
        runner.call { store.exportCsv(columns.map { it.toInput() }, zoneId()) }

    override suspend fun exportCsv(columns: List<CsvColumn>, target: FileLocation): Int {
        val bytes = exportCsv(columns)
        runner.io {
            when (target) {
                is FileLocation.Path -> File(target.path).writeBytes(bytes)
                is FileLocation.Document -> streams.openOutput(target.uri).use { it.write(bytes) }
            }
        }
        return bytes.size
    }

    override suspend fun importCsv(bytes: ByteArray): CsvImportResult = runner.write {
        store.importCsvSummary(bytes).let { CsvImportResult(it.imported.toInt(), it.createdTags.toInt()) }
    }

    override suspend fun importCsv(source: FileLocation): CsvImportResult {
        val bytes =
            runner.io {
                when (source) {
                    is FileLocation.Path -> File(source.path).readBytes()
                    is FileLocation.Document -> streams.openInput(source.uri).use { it.readBytes() }
                }
            }
        return importCsv(bytes)
    }

    private suspend fun <T> withLocalCopy(source: FileLocation, suffix: String, block: suspend (String) -> T): T {
        val temp = runner.io { tempFile(suffix) }
        try {
            runner.io {
                temp.outputStream().use { output -> open(source).use { input -> input.copyTo(output) } }
            }
            return block(temp.path)
        } finally {
            runner.cleanup { deleteWithSideFiles(temp) }
        }
    }

    private fun open(source: FileLocation): InputStream = when (source) {
        is FileLocation.Path -> File(source.path).inputStream()
        is FileLocation.Document -> streams.openInput(source.uri)
    }

    private fun tempFile(suffix: String): File {
        tempDir.mkdirs()
        return File.createTempFile(DataConstants.TEMP_FILE_PREFIX, suffix, tempDir)
    }

    private fun deleteWithSideFiles(file: File) {
        file.delete()
        DataConstants.SQLITE_SIDE_FILE_SUFFIXES.forEach { File(file.path + it).delete() }
    }
}

private val csvKeys: Map<CsvColumnKey, CsvColumnKeyInput> =
    mapOf(
        CsvColumnKey.Id to CsvColumnKeyInput.ID,
        CsvColumnKey.AmountDisplay to CsvColumnKeyInput.AMOUNT_DISPLAY,
        CsvColumnKey.AmountMinor to CsvColumnKeyInput.AMOUNT_MINOR,
        CsvColumnKey.CurrencyCode to CsvColumnKeyInput.CURRENCY_CODE,
        CsvColumnKey.CurrencyExponent to CsvColumnKeyInput.CURRENCY_EXPONENT,
        CsvColumnKey.Notes to CsvColumnKeyInput.NOTES,
        CsvColumnKey.SpentAt to CsvColumnKeyInput.SPENT_AT,
        CsvColumnKey.Tags to CsvColumnKeyInput.TAGS,
        CsvColumnKey.ExchangeRate to CsvColumnKeyInput.EXCHANGE_RATE,
        CsvColumnKey.RateSource to CsvColumnKeyInput.RATE_SOURCE,
        CsvColumnKey.RateDate to CsvColumnKeyInput.RATE_DATE,
        CsvColumnKey.MainAmountMinor to CsvColumnKeyInput.MAIN_AMOUNT_MINOR,
        CsvColumnKey.MainCurrencyCode to CsvColumnKeyInput.MAIN_CURRENCY_CODE,
    )

internal fun CsvColumnConfigOut.toDomain(): CsvColumn = CsvColumn(
    key = csvKeys.entries.first { it.value == key }.key,
    header = header,
    tagsAsIds = tagsAsIds,
    amountMinorDivided = amountMinorDivided,
    spentAtDateOnly = spentAtDateOnly,
    mainAmountDivided = mainAmountDivided,
)

internal fun CsvColumn.toInput(): CsvColumnConfigOut =
    CsvColumnConfigOut(csvKeys.getValue(key), header, tagsAsIds, amountMinorDivided, spentAtDateOnly, mainAmountDivided)
