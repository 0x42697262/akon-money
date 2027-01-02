package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.scan.ModelCatalogEntry
import com.wineff.akonmoney.domain.scan.ModelSource
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long

internal class ScanSettingsRepositoryImpl(private val runner: CoreRunner, private val catalogJson: () -> String) :
    ScanSettingsRepository {
    private val catalog: List<ModelCatalogEntry> by lazy { ModelCatalog.parse(catalogJson()) }

    override fun settings(): Flow<ScanSettings> = runner.observe { ScanSettingsCodec.decode(appStateValues()) }

    override suspend fun setSuggestTags(enabled: Boolean) {
        runner.write { store.putAppState(PreferenceKeys.SCAN_SUGGEST_TAGS, PreferenceCodec.encodeBoolean(enabled)) }
    }

    override suspend fun setReader(reader: ScanReader) {
        runner.write { store.putAppState(PreferenceKeys.SCAN_READER, ScanSettingsCodec.encodeReader(reader)) }
    }

    override suspend fun setDetail(detail: ScanDetail) {
        runner.write { store.putAppState(PreferenceKeys.SCAN_PROGRESS_DETAIL, ScanSettingsCodec.encodeDetail(detail)) }
    }

    override suspend fun setLayout(layout: ScanReviewLayout) {
        runner.write { store.putAppState(PreferenceKeys.SCAN_REVIEW_LAYOUT, ScanSettingsCodec.encodeLayout(layout)) }
    }

    override fun modelCatalog(): List<ModelCatalogEntry> = catalog
}

object ScanSettingsCodec {
    private val readers = mapOf(ScanReader.Automatic to "auto", ScanReader.Small to "small", ScanReader.Tiny to "tiny")
    private val details =
        mapOf(
            ScanDetail.Minimal to "minimal",
            ScanDetail.Standard to "standard",
            ScanDetail.Detailed to "detailed",
            ScanDetail.Technical to "technical",
        )
    private val layouts = mapOf(ScanReviewLayout.Sections to "sections", ScanReviewLayout.Tabs to "tabs")

    fun decode(raw: Map<String, String>): ScanSettings {
        val defaults = ScanSettings()
        return ScanSettings(
            suggestTags = PreferenceCodec.decodeBoolean(raw[PreferenceKeys.SCAN_SUGGEST_TAGS], defaults.suggestTags),
            reader =
            raw[PreferenceKeys.SCAN_READER]?.let { value -> readers.entries.firstOrNull { it.value == value }?.key }
                ?: defaults.reader,
            detail = details.keyOf(raw[PreferenceKeys.SCAN_PROGRESS_DETAIL]) ?: defaults.detail,
            layout = layouts.keyOf(raw[PreferenceKeys.SCAN_REVIEW_LAYOUT]) ?: defaults.layout,
        )
    }

    fun encodeDetail(detail: ScanDetail): String = details.getValue(detail)

    fun encodeLayout(layout: ScanReviewLayout): String = layouts.getValue(layout)

    fun isDetail(value: String): Boolean = value in details.values

    fun isLayout(value: String): Boolean = value in layouts.values

    private fun <T> Map<T, String>.keyOf(value: String?): T? = entries.firstOrNull { it.value == value }?.key

    fun encodeReader(reader: ScanReader): String = readers.getValue(reader)

    fun isReader(value: String): Boolean = value in readers.values
}

internal object ModelCatalog {
    private const val MODELS = "models"
    private const val ID = "id"
    private const val NAME = "display_name"
    private const val FAMILY = "family"
    private const val CONTEXT = "context_size"
    private const val QUANTIZATION = "quantization"
    private const val SIZE = "size_bytes"
    private const val SOURCES = "sources"
    private const val LABEL = "label"
    private const val URL = "url"
    private const val SHA256 = "sha256"

    fun parse(text: String): List<ModelCatalogEntry> {
        val root = Json.parseToJsonElement(text).jsonObject
        return root[MODELS]?.jsonArray.orEmpty().map { element ->
            val model = element.jsonObject
            ModelCatalogEntry(
                id = model.text(ID),
                displayName = model.text(NAME),
                family = model.text(FAMILY),
                contextSize = model.getValue(CONTEXT).jsonPrimitive.int,
                quantization = model.text(QUANTIZATION),
                sizeBytes = model.getValue(SIZE).jsonPrimitive.long,
                sources =
                model[SOURCES]?.jsonArray.orEmpty().map { source ->
                    ModelSource(source.jsonObject.text(LABEL), source.jsonObject.text(URL))
                },
                sha256 = model[SHA256]?.jsonPrimitive?.contentOrNull,
            )
        }
    }

    private fun JsonObject.text(key: String): String = getValue(key).jsonPrimitive.content
}
