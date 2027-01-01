package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvFormat
import com.wineff.akonmoney.domain.model.CsvLayout
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvSeparator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val TAXES_JSON =
    """[{"name":"Taxes","columns":[{"key":"spent_at","header":"Date"},{"key":"main_amount_minor","header":""}],""" +
        """"amounts_divided":false,"date_only":true,"tags_as_ids":true,"separator":"semicolon"}]"""

class CsvPresetCodecTest {
    private val taxes =
        CsvPreset(
            "Taxes",
            CsvLayout.of(
                listOf(CsvColumnKey.SpentAt, CsvColumnKey.MainAmountMinor),
                CsvFormat(
                    amountsDivided = false,
                    dateOnly = true,
                    tagsAsIds = true,
                    separator = CsvSeparator.Semicolon,
                ),
                mapOf(CsvColumnKey.SpentAt to "Date"),
            ),
        )

    @Test
    fun `the presets live in their own new synced key`() {
        assertEquals("akon-money:csv-presets:v1", PreferenceKeys.CSV_PRESETS)
    }

    @Test
    fun `presets encode to exact bytes with only the chosen columns in their order`() {
        assertEquals(TAXES_JSON, CsvPresetCodec.encode(listOf(taxes)))
        assertEquals("[]", CsvPresetCodec.encode(emptyList()))
    }

    @Test
    fun `presets decode what they encode with every column key and separator`() {
        val every =
            CsvSeparator.entries.map { separator ->
                CsvPreset(
                    separator.name,
                    CsvLayout.of(CsvColumnKey.entries.reversed(), CsvFormat(separator = separator)),
                )
            }

        assertEquals(listOf(taxes), CsvPresetCodec.decode(TAXES_JSON))
        assertEquals(every, CsvPresetCodec.decode(CsvPresetCodec.encode(every)))
        assertEquals(emptyList(), CsvPresetCodec.decode(null))
    }

    @Test
    fun `a corrupt value is ignored and a corrupt preset is dropped`() {
        listOf("", "{", "{}", "\"x\"", "[1]", """[{"name":"A"}]""").forEach { broken ->
            assertEquals(emptyList(), CsvPresetCodec.decode(broken), broken)
        }
        val good = TAXES_JSON.removePrefix("[").removeSuffix("]")
        val broken =
            listOf(
                """{"name":"","columns":[{"key":"notes","header":""}],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"comma"}""",
                """{"name":"B","columns":[],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"comma"}""",
                """{"name":"C","columns":[{"key":"nope","header":""}],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"comma"}""",
                """{"name":"D","columns":[{"key":"notes","header":""},{"key":"notes","header":""}],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"comma"}""",
                """{"name":"E","columns":[{"key":"notes","header":""}],"amounts_divided":"yes","date_only":true,"tags_as_ids":false,"separator":"comma"}""",
                """{"name":"F","columns":[{"key":"notes","header":""}],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"pipe"}""",
                """{"name":"Taxes","columns":[{"key":"notes","header":""}],"amounts_divided":true,"date_only":true,"tags_as_ids":false,"separator":"comma"}""",
            )

        assertEquals(listOf(taxes), CsvPresetCodec.decode("[" + (listOf(good) + broken).joinToString(",") + "]"))
    }

    @Test
    fun `only a value with a corrupt preset is malformed`() {
        assertTrue(CsvPresetCodec.isValid(TAXES_JSON))
        assertTrue(CsvPresetCodec.isValid("[]"))
        assertFalse(CsvPresetCodec.isValid("{"))
        assertFalse(CsvPresetCodec.isValid("""[{"name":"A"}]"""))
        assertEquals(
            setOf(PreferenceKeys.CSV_PRESETS),
            PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.CSV_PRESETS to "[1]")),
        )
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.CSV_PRESETS to TAXES_JSON)))
    }
}
