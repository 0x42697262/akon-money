package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanBatchDuplicate
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanReadability
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.flow.Flow

interface ScanRepository {
    suspend fun parse(page: OcrPage, currencyCode: String): ScanParse

    suspend fun notes(sharedNote: String, rowNotes: List<String>): List<ScanNote>

    fun sharedNoteMaxChars(): Int

    suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>>

    suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate>

    suspend fun batchDuplicates(
        queries: List<ScanDuplicateQuery>,
        photos: List<Int>,
        candidates: List<Boolean>,
    ): List<ScanBatchDuplicate> = emptyList()

    fun readability(page: OcrPage): ScanReadability? = null

    suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?): ScanTotals

    fun dollarCodes(): List<String>

    suspend fun recentCurrencies(): List<String>

    suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense>
}

interface ScanImages {
    suspend fun preview(source: String, maxSide: Int): ScanPreview

    suspend fun read(source: String, crop: ScanCrop, reader: ScanReader, onProgress: (Float) -> Unit): OcrPage

    suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit): OcrPage

    fun newCaptureFile(): String

    suspend fun discard(source: String)

    suspend fun discardEarlierCaptures()

    fun notices(): List<ThirdPartyNotice>
}

enum class ScanReader { Automatic, Small, Tiny }

enum class ScanDetail { Minimal, Standard, Detailed, Technical }

enum class ScanReviewLayout { Sections, Tabs }

data class ScanSettings(
    val suggestTags: Boolean = true,
    val reader: ScanReader = ScanReader.Automatic,
    val detail: ScanDetail = ScanDetail.Detailed,
    val layout: ScanReviewLayout = ScanReviewLayout.Sections,
)

data class ModelSource(val label: String, val url: String)

data class ModelCatalogEntry(
    val id: String,
    val displayName: String,
    val family: String,
    val contextSize: Int,
    val quantization: String,
    val sizeBytes: Long,
    val sources: List<ModelSource>,
    val sha256: String?,
) {
    val verified: Boolean get() = sha256 != null
}

interface ScanSettingsRepository {
    fun settings(): Flow<ScanSettings>

    suspend fun setSuggestTags(enabled: Boolean)

    suspend fun setReader(reader: ScanReader)

    suspend fun setDetail(detail: ScanDetail)

    suspend fun setLayout(layout: ScanReviewLayout)

    fun modelCatalog(): List<ModelCatalogEntry>
}
