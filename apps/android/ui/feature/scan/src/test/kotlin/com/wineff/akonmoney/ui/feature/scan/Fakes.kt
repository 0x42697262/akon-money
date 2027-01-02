package com.wineff.akonmoney.ui.feature.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanBatchDuplicate
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanCurrencySum
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateMatch
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanLine
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.scan.ModelCatalogEntry
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanNotifications
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import java.lang.reflect.Proxy
import java.time.LocalDate

val PHP = Currency("PHP", "₱", 2, true)
val USD = Currency("USD", "$", 2, true)
val EATING_OUT = Tag(5, "Eating Out", "#FF9500", "Food", false)
val DRINKS = Tag(6, "Drinks", "#30B0C7", "Food", false)
val TAXES = Tag(7, "Taxes and Fees", "#8E8E93", "Bills", false)
val RECEIPT_DATE: LocalDate = LocalDate.of(2026, 12, 28)
val PAST_DATE: LocalDate = LocalDate.of(2026, 12, 20)

inline fun <reified T> unused(): T =
    Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, _ ->
        error("unused: ${method.name}")
    } as T

fun row(name: String, minor: Long, kind: ScanRowKind = ScanRowKind.Item, flag: ScanRowFlag? = null) = ScanRow(
    kind = kind,
    name = name,
    note = name,
    amountMinor = minor,
    date = RECEIPT_DATE,
    included = flag == null,
    flags = listOfNotNull(flag),
)

fun receipt(rows: List<ScanRow> = sampleRows(), total: Long? = 123_400) = ScanParse(
    rows = rows,
    currencyCode = "PHP",
    date = RECEIPT_DATE,
    time = java.time.LocalTime.of(19, 42),
    storeName = "Kusina Verde",
    totalMinor = total,
    totalPrinted = total != null,
    vat = ScanVat.Inside,
    discountSeen = true,
    lines = listOf(ScanLine("TOTAL", 123_400, ScanLineReason.Total), ScanLine("CASH", 150_000, ScanLineReason.Tender)),
    problems = emptyList(),
)

fun sampleRows() = listOf(
    row("CHKN ADOBO · 2 × ₱195", 39_000),
    row("PNCT CANTON", 24_500),
    row("ICED TEA · 2 × ₱65", 13_000),
    row("LUMPIA SHNGHI", 67_000),
    row("SVC CHG", 10_000, ScanRowKind.Service),
    row("VAT 12%", 12_150, ScanRowKind.Tax, ScanRowFlag.VatInside),
)

class FakeImages : ScanImages {
    val discarded = mutableListOf<String>()

    override suspend fun preview(source: String, maxSide: Int) = ScanPreview(2, 3, IntArray(6))

    override suspend fun read(source: String, crop: ScanCrop, reader: ScanReader, onProgress: (Float) -> Unit) =
        OcrPage(1, 1, emptyList())

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit) = OcrPage(1, 1, emptyList())

    override fun newCaptureFile(): String = "/cache/scan/capture-1.jpg"

    override suspend fun discard(source: String) {
        discarded += source
    }

    override suspend fun discardEarlierCaptures() = Unit

    override fun notices(): List<ThirdPartyNotice> = emptyList()
}

class FakeScans(var parse: ScanParse = receipt()) : ScanRepository {
    val saved = mutableListOf<List<ExpenseDraft>>()
    var saveFailure: DomainError? = null
    var duplicateNotes: Map<String, Expense> = emptyMap()
    var suggestions: Map<String, List<TagSuggestion>> =
        mapOf("CHKN ADOBO · 2 × ₱195" to listOf(TagSuggestion(EATING_OUT.id, TagReason.SameItem(PAST_DATE))))
    val queries = mutableListOf<TagQuery>()
    var recent: List<String> = listOf("USD", "EUR", "JPY")

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse = parse

    override suspend fun notes(sharedNote: String, rowNotes: List<String>): List<ScanNote> = rowNotes.map { row ->
        val text = listOf(sharedNote, row).filter { it.isNotBlank() }.joinToString(" · ")
        if (text.length > MAX) ScanNote(text.take(MAX - 1) + "…", true, true) else ScanNote(text, false, true)
    }

    override fun sharedNoteMaxChars(): Int = MAX_SHARED

    override suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>> {
        this.queries += queries
        return queries.map { query -> suggestions[query.note].orEmpty() }
    }

    override suspend fun batchDuplicates(
        queries: List<ScanDuplicateQuery>,
        photos: List<Int>,
        candidates: List<Boolean>,
    ): List<ScanBatchDuplicate> = queries.indices.mapNotNull { index ->
        val query = queries[index]
        val earlier =
            queries.indices.lastOrNull { other ->
                candidates[other] && photos[other] < photos[index] &&
                    queries[other].amountMinor == query.amountMinor && queries[other].note == query.note
            }
        earlier?.let { ScanBatchDuplicate(index, ScanDuplicateMatch.Likely, it) }
    }

    override suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate> =
        queries.mapIndexedNotNull { index, query ->
            duplicateNotes[query.note]?.let { ScanDuplicate(index, ScanDuplicateMatch.Likely, it) }
        }

    override suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?): ScanTotals {
        val same = rows.filter { it.currencyCode == currencyCode }
        var sum = 0L
        same.forEach { sum += it.amountMinor }
        val difference = printedTotalMinor?.let { sum - it }
        val mains = rows.map { mainOf(it) }
        val byCurrency =
            rows.groupBy {
                it.currencyCode
            }.map { (code, group) -> ScanCurrencySum(code, group.sumOf { it.amountMinor }) }
        return ScanTotals(
            rows.size,
            sum,
            rows.size - same.size,
            difference,
            difference == 0L && same.size == rows.size,
            byCurrency,
            if (mains.all { it != null }) mains.sumOf { it ?: 0L } else null,
            mains,
        )
    }

    private fun mainOf(row: ScanAmount): Long? {
        if (row.currencyCode == PHP.code) return row.amountMinor
        row.mainAmountMinor?.let { return it }
        val rate = row.rate ?: return null
        val exponent = ALL_CURRENCIES.first { it.code == row.currencyCode }.exponent
        return java.math.BigDecimal(row.amountMinor).movePointLeft(exponent).multiply(java.math.BigDecimal(rate))
            .movePointRight(PHP.exponent).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }

    override fun dollarCodes(): List<String> = listOf("USD", "SGD", "AUD", "HKD", "CAD")

    override suspend fun recentCurrencies(): List<String> = recent

    override suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense> {
        saveFailure?.let { throw it }
        saved += drafts
        return drafts.mapIndexed { index, draft ->
            expense(
                100L + index,
                (draft.amount as com.wineff.akonmoney.domain.model.DraftAmount.Minor).value,
                draft.notes,
            )
        }
    }

    companion object {
        const val MAX = 64
        const val MAX_SHARED = 59
    }
}

fun expense(id: Long, minor: Long, note: String, spentOn: LocalDate = RECEIPT_DATE) = Expense(
    id = id,
    amountMinor = minor,
    currency = PHP,
    mainAmountMinor = minor,
    mainCurrency = PHP,
    exchangeRate = "1",
    rateSource = RateOrigin.Same,
    rateDate = null,
    notes = note,
    spentAt = "${spentOn}T12:00:00+08:00",
    spentOn = spentOn,
    createdAt = "",
    updatedAt = "",
    tags = emptyList(),
    amountDisplay = "₱" + minor / 100,
    mainAmountDisplay = "₱" + minor / 100,
)

class FakeSettings(initial: ScanSettings = ScanSettings()) : ScanSettingsRepository {
    val state = MutableStateFlow(initial)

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

object QuietNotifications : ScanNotifications {
    override fun ready(rows: Int) = Unit

    override fun failed() = Unit

    override fun clear() = Unit
}

class FakeTags(initial: List<Tag> = listOf(EATING_OUT, DRINKS, TAXES)) : TagRepository by unused<TagRepository>() {
    val all = MutableStateFlow(initial)
    val created = mutableListOf<TagDraft>()
    var createFailure: DomainError? = null

    override fun tags(): Flow<List<Tag>> = all

    override suspend fun create(draft: TagDraft): Tag {
        createFailure?.let { throw it }
        created += draft
        val tag = Tag(NEW_TAG_ID + created.size, draft.name, draft.color, draft.category, draft.isTransfer)
        all.value = all.value + tag
        return tag
    }

    private companion object {
        const val NEW_TAG_ID = 100L
    }
}

fun fakeTags(): TagRepository = FakeTags()

fun fakePreferences(): PreferencesRepository = object : PreferencesRepository by unused<PreferencesRepository>() {
    override fun preferences(): Flow<Preferences> = flowOf(Preferences())
}

val JPY = Currency("JPY", "¥", 0, true)
val EUR = Currency("EUR", "€", 2, true)
val SGD = Currency("SGD", "S$", 2, true)
val AUD = Currency("AUD", "A$", 2, true)
val HKD = Currency("HKD", "HK$", 2, true)
val CAD = Currency("CAD", "C$", 2, true)
val ALL_CURRENCIES = listOf(PHP, USD, EUR, JPY, AUD, CAD, HKD, SGD)

class FakeCurrency : CurrencyRepository by unused<CurrencyRepository>() {
    var rates: Map<String, String> = mapOf("USD" to "58.15", "JPY" to "0.372", "EUR" to "63.10", "SGD" to "43.20")
    val asked = mutableListOf<Pair<String, LocalDate>>()

    override suspend fun currencies(): List<Currency> = ALL_CURRENCIES

    override fun mainCurrency(): Flow<Currency> = flowOf(PHP)

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution {
        asked += currencyCode to date
        if (currencyCode == PHP.code) return RateResolution.Same
        val rate = rates[currencyCode] ?: return RateResolution.NeedsManualRate(null)
        return RateResolution.Resolved(ExchangeRate(rate, RateOrigin.Ecb, date))
    }

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long {
        val exponent = ALL_CURRENCIES.first { it.code == currencyCode }.exponent
        return java.math.BigDecimal(expression).movePointRight(exponent)
            .setScale(0, java.math.RoundingMode.HALF_UP).toLong()
    }
}

fun fakeCurrency(): CurrencyRepository = FakeCurrency()

fun session(scope: CoroutineScope, scans: ScanRepository, settings: ScanSettingsRepository = FakeSettings()) =
    ScanSession(FakeImages(), scans, settings, { "PHP" }, QuietNotifications, scope) { 0L }
