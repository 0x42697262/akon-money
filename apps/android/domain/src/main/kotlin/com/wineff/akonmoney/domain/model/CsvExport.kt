package com.wineff.akonmoney.domain.model

import java.time.LocalDate

enum class CsvSeparator { Comma, Semicolon, Tab }

data class CsvColumnChoice(val key: CsvColumnKey, val header: String = "", val enabled: Boolean = true)

data class CsvFormat(
    val amountsDivided: Boolean = true,
    val dateOnly: Boolean = true,
    val tagsAsIds: Boolean = false,
    val separator: CsvSeparator = CsvSeparator.Comma,
)

data class CsvLayout(val columns: List<CsvColumnChoice>, val format: CsvFormat) {
    val enabledKeys: List<CsvColumnKey> get() = columns.filter { it.enabled }.map { it.key }

    fun exportColumns(): List<CsvColumn> = columns.filter { it.enabled }.map(::columnOf)

    fun allColumns(): List<CsvColumn> = columns.map(::columnOf)

    private fun columnOf(choice: CsvColumnChoice): CsvColumn = CsvColumn(
        key = choice.key,
        header = choice.header.trim(),
        tagsAsIds = choice.key == CsvColumnKey.Tags && format.tagsAsIds,
        amountMinorDivided = choice.key == CsvColumnKey.AmountMinor && format.amountsDivided,
        spentAtDateOnly = choice.key == CsvColumnKey.SpentAt && format.dateOnly,
        mainAmountDivided = choice.key == CsvColumnKey.MainAmountMinor && format.amountsDivided,
    )

    fun toggle(key: CsvColumnKey): CsvLayout =
        copy(columns = columns.map { if (it.key == key) it.copy(enabled = !it.enabled) else it })

    fun rename(key: CsvColumnKey, header: String): CsvLayout =
        copy(columns = columns.map { if (it.key == key) it.copy(header = header) else it })

    fun move(key: CsvColumnKey, offset: Int): CsvLayout {
        val from = columns.indexOfFirst { it.key == key }
        val to = from + offset
        if (from < 0 || to !in columns.indices) return this
        val moved = columns.toMutableList()
        moved.add(to, moved.removeAt(from))
        return copy(columns = moved)
    }

    companion object {
        fun of(
            keys: List<CsvColumnKey>,
            format: CsvFormat,
            headers: Map<CsvColumnKey, String> = emptyMap(),
        ): CsvLayout = CsvLayout(
            columns =
            keys.distinct().map { CsvColumnChoice(it, headers[it].orEmpty()) } +
                CsvColumnKey.entries.filterNot { it in keys }.map { CsvColumnChoice(it, enabled = false) },
            format = format,
        )
    }
}

data class CsvPreset(val name: String, val layout: CsvLayout)

enum class CsvBuiltInPreset { Spreadsheet, Reimportable, MainCurrencyOnly }

object CsvPresets {
    private val spreadsheetKeys =
        listOf(
            CsvColumnKey.SpentAt,
            CsvColumnKey.Notes,
            CsvColumnKey.AmountMinor,
            CsvColumnKey.CurrencyCode,
            CsvColumnKey.Tags,
        )
    private val reimportKeys =
        listOf(
            CsvColumnKey.AmountMinor,
            CsvColumnKey.CurrencyCode,
            CsvColumnKey.CurrencyExponent,
            CsvColumnKey.Notes,
            CsvColumnKey.SpentAt,
            CsvColumnKey.Tags,
            CsvColumnKey.ExchangeRate,
            CsvColumnKey.RateSource,
            CsvColumnKey.RateDate,
            CsvColumnKey.MainAmountMinor,
            CsvColumnKey.MainCurrencyCode,
        )
    private val mainOnlyKeys =
        listOf(CsvColumnKey.SpentAt, CsvColumnKey.Notes, CsvColumnKey.Tags, CsvColumnKey.MainAmountMinor)

    fun layout(preset: CsvBuiltInPreset): CsvLayout = when (preset) {
        CsvBuiltInPreset.Spreadsheet -> CsvLayout.of(spreadsheetKeys, CsvFormat(amountsDivided = true, dateOnly = true))

        CsvBuiltInPreset.Reimportable -> CsvLayout.of(reimportKeys, CsvFormat(amountsDivided = false, dateOnly = false))

        CsvBuiltInPreset.MainCurrencyOnly -> CsvLayout.of(
            mainOnlyKeys,
            CsvFormat(amountsDivided = true, dateOnly = true),
        )
    }
}

data class CsvExportFilter(
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val includeTagIds: List<Long> = emptyList(),
    val excludeTagIds: List<Long> = emptyList(),
    val currencyCode: String? = null,
)

data class CsvExportRequest(
    val columns: List<CsvColumn>,
    val filter: CsvExportFilter = CsvExportFilter(),
    val separator: CsvSeparator = CsvSeparator.Comma,
)

data class CsvExportSummary(val preview: String, val rowCount: Long, val sizeBytes: Long, val currencies: List<String>)
