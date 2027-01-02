package com.wineff.akonmoney

import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.scan.ModelCatalogEntry
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanNotifications
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeScanRepository : ScanRepository {
    override suspend fun parse(page: OcrPage, currencyCode: String) = ScanParse(
        rows = emptyList(),
        currencyCode = currencyCode,
        date = null,
        time = null,
        storeName = null,
        totalMinor = null,
        totalPrinted = false,
        vat = ScanVat.NotPrinted,
        discountSeen = false,
        lines = emptyList(),
        problems = emptyList(),
    )

    override suspend fun notes(sharedNote: String, rowNotes: List<String>) = rowNotes.map { ScanNote(it, false, true) }

    override fun sharedNoteMaxChars(): Int = SHARED_MAX

    override suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>> =
        queries.map { emptyList() }

    override suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate> = emptyList()

    override suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?) =
        ScanTotals(rows.size, 0, 0, null, false)

    override suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense> = emptyList()

    override fun dollarCodes(): List<String> = listOf("USD")

    override suspend fun recentCurrencies(): List<String> = emptyList()

    private companion object {
        const val SHARED_MAX = 59
    }
}

class FakeScanImages : ScanImages {
    override suspend fun preview(source: String, maxSide: Int) = ScanPreview(1, 1, IntArray(1))

    override suspend fun read(source: String, crop: ScanCrop, reader: ScanReader, onProgress: (Float) -> Unit) =
        OcrPage(1, 1, emptyList())

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit) = OcrPage(1, 1, emptyList())

    override fun newCaptureFile(): String = "capture.jpg"

    override suspend fun discard(source: String) = Unit

    override suspend fun discardEarlierCaptures() = Unit

    override fun notices(): List<ThirdPartyNotice> = emptyList()
}

class FakeScanSettings : ScanSettingsRepository {
    private val state = MutableStateFlow(ScanSettings())

    override fun settings(): Flow<ScanSettings> = state

    override suspend fun setSuggestTags(enabled: Boolean) {
        state.value = state.value.copy(suggestTags = enabled)
    }

    override suspend fun setReader(reader: ScanReader) {
        state.value = state.value.copy(reader = reader)
    }

    override suspend fun setDetail(detail: ScanDetail) {
        state.value = state.value.copy(detail = detail)
    }

    override suspend fun setLayout(layout: ScanReviewLayout) {
        state.value = state.value.copy(layout = layout)
    }

    override fun modelCatalog(): List<ModelCatalogEntry> = emptyList()
}

object NoScanNotifications : ScanNotifications {
    override fun ready(rows: Int) = Unit

    override fun failed() = Unit

    override fun clear() = Unit
}
