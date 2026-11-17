package com.wineff.akonmoney.ui.feature.backup

import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvImportResult
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.BackupRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

val DEFAULT_COLUMNS: List<CsvColumn> =
    listOf(
        CsvColumn(CsvColumnKey.Id, "id"),
        CsvColumn(CsvColumnKey.AmountDisplay, "amount"),
        CsvColumn(CsvColumnKey.AmountMinor, "amount_minor"),
        CsvColumn(CsvColumnKey.CurrencyCode, "currency_code"),
        CsvColumn(CsvColumnKey.CurrencyExponent, "currency_exponent"),
        CsvColumn(CsvColumnKey.Notes, "notes"),
        CsvColumn(CsvColumnKey.SpentAt, "spent_at"),
        CsvColumn(CsvColumnKey.Tags, "tags"),
    )

class FakeBackupRepository(stats: DbStats = DbStats(1_258_291, 2_169, 41, 7)) : BackupRepository {
    val stats = MutableStateFlow(stats)
    var summary = BackupSummary(expenseCount = 2_169, tagCount = 41, schemaVersion = 6)
    var failure: Exception? = null
    var importFailure: Exception? = null
    var imported = 0
    var createdTags = 0
    var snapshotSize = 1_258_291L
    val validated = mutableListOf<FileLocation>()
    val restored = mutableListOf<FileLocation>()
    val snapshots = mutableListOf<FileLocation>()
    val exported = mutableListOf<Pair<List<CsvColumn>, FileLocation>>()
    val sized = mutableListOf<List<CsvColumn>>()

    override fun stats(): Flow<DbStats> = stats

    override suspend fun validate(source: FileLocation): BackupSummary {
        failure?.let { throw it }
        validated += source
        return summary
    }

    override suspend fun restore(source: FileLocation) {
        failure?.let { throw it }
        restored += source
    }

    override suspend fun snapshot(target: FileLocation): Long {
        failure?.let { throw it }
        snapshots += target
        return snapshotSize
    }

    override suspend fun defaultCsvColumns(): List<CsvColumn> = DEFAULT_COLUMNS

    override suspend fun exportCsv(columns: List<CsvColumn>): ByteArray {
        sized += columns
        return ByteArray(sizeFor(columns))
    }

    override suspend fun exportCsv(columns: List<CsvColumn>, target: FileLocation): Int {
        failure?.let { throw it }
        exported += columns to target
        return sizeFor(columns)
    }

    override suspend fun importCsv(bytes: ByteArray): CsvImportResult = CsvImportResult(imported, createdTags)

    override suspend fun importCsv(source: FileLocation): CsvImportResult {
        importFailure?.let { throw it }
        return CsvImportResult(imported, createdTags)
    }

    companion object {
        const val BYTES_PER_COLUMN = 1_000

        fun sizeFor(columns: List<CsvColumn>): Int =
            columns.sumOf { BYTES_PER_COLUMN + it.header.length + if (it.tagsAsIds) 1 else 0 }
    }
}
