package com.wineff.akonmoney.domain.model

data class DbStats(val sizeBytes: Long, val expenseCount: Long, val tagCount: Long, val schemaVersion: Long)

data class BackupSummary(val expenseCount: Long, val tagCount: Long, val schemaVersion: Long)

data class CsvImportResult(val imported: Int, val createdTags: Int)

data class AppStateEntry(val key: String, val version: Long, val value: String, val updatedAt: String)

sealed interface FileLocation {
    data class Path(val path: String) : FileLocation

    data class Document(val uri: String) : FileLocation
}

enum class CsvColumnKey {
    Id,
    AmountDisplay,
    AmountMinor,
    CurrencyCode,
    CurrencyExponent,
    Notes,
    SpentAt,
    Tags,
    ExchangeRate,
    RateSource,
    RateDate,
    MainAmountMinor,
    MainCurrencyCode,
}

data class CsvColumn(
    val key: CsvColumnKey,
    val header: String,
    val tagsAsIds: Boolean = false,
    val amountMinorDivided: Boolean = false,
    val spentAtDateOnly: Boolean = false,
    val mainAmountDivided: Boolean = false,
)
