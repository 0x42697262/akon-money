package com.wineff.akonmoney.domain.model

import kotlin.test.Test
import kotlin.test.assertEquals

class CsvPresetsTest {
    @Test
    fun `the spreadsheet preset exports date note amount currency and tags with divided amounts and dates only`() {
        val columns = CsvPresets.layout(CsvBuiltInPreset.Spreadsheet).exportColumns()

        assertEquals(
            listOf(
                CsvColumn(CsvColumnKey.SpentAt, "", spentAtDateOnly = true),
                CsvColumn(CsvColumnKey.Notes, ""),
                CsvColumn(CsvColumnKey.AmountMinor, "", amountMinorDivided = true),
                CsvColumn(CsvColumnKey.CurrencyCode, ""),
                CsvColumn(CsvColumnKey.Tags, ""),
            ),
            columns,
        )
    }

    @Test
    fun `the re-importable preset keeps every column import reads in minor units and full timestamps`() {
        val layout = CsvPresets.layout(CsvBuiltInPreset.Reimportable)

        assertEquals(
            CsvColumnKey.entries - CsvColumnKey.Id - CsvColumnKey.AmountDisplay,
            layout.enabledKeys.sortedBy { it.ordinal },
        )
        assertEquals(CsvFormat(amountsDivided = false, dateOnly = false), layout.format)
        assertEquals(emptyList(), layout.exportColumns().filter { it.amountMinorDivided || it.spentAtDateOnly })
    }

    @Test
    fun `amounts as 1234_50 divide both amount columns and the main currency preset uses it`() {
        val columns = CsvPresets.layout(CsvBuiltInPreset.MainCurrencyOnly).exportColumns()
        val undivided =
            CsvLayout.of(
                listOf(CsvColumnKey.AmountMinor, CsvColumnKey.MainAmountMinor),
                CsvFormat(amountsDivided = false),
            )

        assertEquals(CsvColumn(CsvColumnKey.MainAmountMinor, "", mainAmountDivided = true), columns.last())
        assertEquals(
            listOf(CsvColumn(CsvColumnKey.AmountMinor, ""), CsvColumn(CsvColumnKey.MainAmountMinor, "")),
            undivided.exportColumns(),
        )
        assertEquals(
            listOf(
                CsvColumn(CsvColumnKey.AmountMinor, "", amountMinorDivided = true),
                CsvColumn(CsvColumnKey.MainAmountMinor, "", mainAmountDivided = true),
            ),
            undivided.copy(format = CsvFormat(amountsDivided = true)).exportColumns(),
        )
    }

    @Test
    fun `the main currency preset exports date note tags and the main amount`() {
        assertEquals(
            listOf(CsvColumnKey.SpentAt, CsvColumnKey.Notes, CsvColumnKey.Tags, CsvColumnKey.MainAmountMinor),
            CsvPresets.layout(CsvBuiltInPreset.MainCurrencyOnly).enabledKeys,
        )
    }

    @Test
    fun `every layout lists each column once with the disabled ones after the enabled ones`() {
        CsvBuiltInPreset.entries.forEach { preset ->
            val layout = CsvPresets.layout(preset)
            assertEquals(CsvColumnKey.entries.toSet(), layout.columns.map { it.key }.toSet(), preset.name)
            assertEquals(CsvColumnKey.entries.size, layout.columns.size, preset.name)
            assertEquals(layout.enabledKeys, layout.columns.takeWhile { it.enabled }.map { it.key }, preset.name)
        }
    }

    @Test
    fun `columns toggle rename and move within bounds and the format applies only to its own columns`() {
        val keys = listOf(CsvColumnKey.Notes, CsvColumnKey.MainAmountMinor, CsvColumnKey.Tags)
        val layout =
            CsvLayout.of(keys, CsvFormat(tagsAsIds = true))
                .rename(CsvColumnKey.Notes, "  Memo ")
                .move(CsvColumnKey.Tags, -1)
                .move(CsvColumnKey.Notes, -1)

        assertEquals(listOf(CsvColumnKey.Notes, CsvColumnKey.Tags, CsvColumnKey.MainAmountMinor), layout.enabledKeys)
        assertEquals(
            listOf(
                CsvColumn(CsvColumnKey.Notes, "Memo"),
                CsvColumn(CsvColumnKey.Tags, "", tagsAsIds = true),
                CsvColumn(CsvColumnKey.MainAmountMinor, "", mainAmountDivided = true),
            ),
            layout.exportColumns(),
        )
        assertEquals(layout, layout.move(CsvColumnKey.Notes, -1))
        assertEquals(layout.enabledKeys - CsvColumnKey.Tags, layout.toggle(CsvColumnKey.Tags).enabledKeys)
    }
}
