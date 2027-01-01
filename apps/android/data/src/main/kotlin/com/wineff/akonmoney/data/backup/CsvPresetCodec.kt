package com.wineff.akonmoney.data.backup

import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvFormat
import com.wineff.akonmoney.domain.model.CsvLayout
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvSeparator
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

object CsvPresetCodec {
    private const val VERSION = "version"
    private const val CURRENT_VERSION = 1
    private const val NAME = "name"
    private const val COLUMNS = "columns"
    private const val KEY = "key"
    private const val HEADER = "header"
    private const val AMOUNTS_DIVIDED = "amounts_divided"
    private const val DATE_ONLY = "date_only"
    private const val TAGS_AS_IDS = "tags_as_ids"
    private const val SEPARATOR = "separator"
    private const val FLAG_COUNT = 3

    private val keys =
        mapOf(
            CsvColumnKey.Id to "id",
            CsvColumnKey.AmountDisplay to "amount_display",
            CsvColumnKey.AmountMinor to "amount_minor",
            CsvColumnKey.CurrencyCode to "currency_code",
            CsvColumnKey.CurrencyExponent to "currency_exponent",
            CsvColumnKey.Notes to "notes",
            CsvColumnKey.SpentAt to "spent_at",
            CsvColumnKey.Tags to "tags",
            CsvColumnKey.ExchangeRate to "exchange_rate",
            CsvColumnKey.RateSource to "rate_source",
            CsvColumnKey.RateDate to "rate_date",
            CsvColumnKey.MainAmountMinor to "main_amount_minor",
            CsvColumnKey.MainCurrencyCode to "main_currency_code",
        )
    private val separators =
        mapOf(CsvSeparator.Comma to "comma", CsvSeparator.Semicolon to "semicolon", CsvSeparator.Tab to "tab")

    fun encode(presets: List<CsvPreset>): String = JsonArray(presets.map(::encodeOne)).toString()

    fun decode(raw: String?): List<CsvPreset> {
        val entries = parseArray(raw) ?: return emptyList()
        val decoded = entries.mapNotNull(::decodeOne)
        return decoded.filterIndexed { index, preset -> decoded.indexOfFirst { it.name == preset.name } == index }
    }

    fun withSaved(raw: String?, preset: CsvPreset): String =
        JsonArray(entriesNot(raw, preset.name) + encodeOne(preset)).toString()

    fun withoutName(raw: String?, name: String): String = JsonArray(entriesNot(raw, name)).toString()

    fun isValid(raw: String): Boolean {
        val entries = parseArray(raw) ?: return false
        val current = entries.filterNot(::isFuture)
        val decoded = current.mapNotNull(::decodeOne)
        return decoded.size == current.size && decoded.map { it.name }.distinct().size == decoded.size
    }

    private fun entriesNot(raw: String?, name: String): List<JsonElement> =
        parseArray(raw).orEmpty().filterNot { (it as? JsonObject)?.text(NAME) == name }

    private fun isFuture(element: JsonElement): Boolean {
        val saved = element as? JsonObject ?: return false
        val version = saved.version() ?: return false
        return version > CURRENT_VERSION && saved.text(NAME) != null
    }

    private fun encodeOne(preset: CsvPreset): JsonObject {
        val layout = preset.layout
        return JsonObject(
            mapOf(
                VERSION to JsonPrimitive(CURRENT_VERSION),
                NAME to JsonPrimitive(preset.name),
                COLUMNS to
                    JsonArray(
                        layout.columns.filter { it.enabled }.map { column ->
                            JsonObject(
                                mapOf(
                                    KEY to JsonPrimitive(keys.getValue(column.key)),
                                    HEADER to JsonPrimitive(column.header),
                                ),
                            )
                        },
                    ),
                AMOUNTS_DIVIDED to JsonPrimitive(layout.format.amountsDivided),
                DATE_ONLY to JsonPrimitive(layout.format.dateOnly),
                TAGS_AS_IDS to JsonPrimitive(layout.format.tagsAsIds),
                SEPARATOR to JsonPrimitive(separators.getValue(layout.format.separator)),
            ),
        )
    }

    private fun decodeOne(element: JsonElement): CsvPreset? {
        val saved = (element as? JsonObject)?.takeIf { it.version() == CURRENT_VERSION }
        val name = saved?.text(NAME)?.takeIf { it.isNotBlank() }
        val columns = (saved?.get(COLUMNS) as? JsonArray)?.map(::decodeColumn)
        val format = saved?.let(::formatOf)
        if (name == null || format == null || columns == null) return null
        val picked = columns.filterNotNull()
        val keys = picked.map { it.first }
        val valid = keys.isNotEmpty() && picked.size == columns.size && keys.distinct() == keys
        return if (valid) CsvPreset(name, CsvLayout.of(keys, format, picked.toMap())) else null
    }

    private fun formatOf(saved: JsonObject): CsvFormat? {
        val flags = listOf(AMOUNTS_DIVIDED, DATE_ONLY, TAGS_AS_IDS).mapNotNull { saved.flag(it) }
        val separator = saved.text(SEPARATOR)?.let(::separatorOf)
        if (separator == null || flags.size != FLAG_COUNT) return null
        val (divided, dateOnly, tagIds) = flags
        return CsvFormat(divided, dateOnly, tagIds, separator)
    }

    private fun decodeColumn(element: JsonElement): Pair<CsvColumnKey, String>? {
        val column = element as? JsonObject
        val key = column?.text(KEY)?.let { text -> keys.entries.firstOrNull { it.value == text }?.key }
        val header = column?.text(HEADER)
        return if (key == null || header == null) null else key to header
    }

    private fun separatorOf(text: String): CsvSeparator? = separators.entries.firstOrNull { it.value == text }?.key

    private fun JsonObject.text(field: String): String? =
        (get(field) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun JsonObject.version(): Int? = (get(VERSION) as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun JsonObject.flag(field: String): Boolean? =
        (get(field) as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull

    private fun parseArray(raw: String?): JsonArray? = raw?.let {
        try {
            Json.parseToJsonElement(it) as? JsonArray
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}
