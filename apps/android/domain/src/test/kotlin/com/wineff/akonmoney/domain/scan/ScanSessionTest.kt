package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrLine
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagRowKind
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun row(name: String, amount: Long) =
    ScanRow(ScanRowKind.Item, name, name, amount, null, included = true, flags = emptyList())

private fun parse(rows: List<ScanRow>, problems: List<ScanProblem> = emptyList()) = ScanParse(
    rows = rows,
    currencyCode = "PHP",
    date = null,
    time = null,
    storeName = "KUSINA VERDE",
    totalMinor = null,
    totalPrinted = false,
    vat = ScanVat.NotPrinted,
    discountSeen = false,
    lines = emptyList(),
    problems = problems,
)

private class FakeImages : ScanImages {
    var page = OcrPage(100, 200, listOf(OcrLine("ADOBO 390.00", 0.9, emptyList())))
    var failure: DomainError? = null
    var unexpected: RuntimeException? = null
    var gate: CompletableDeferred<Unit>? = null
    val discarded = mutableListOf<String>()
    var readers = mutableListOf<ScanReader>()

    override suspend fun preview(source: String, maxSide: Int) = ScanPreview(1, 1, IntArray(1))

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        readers += reader
        onProgress(HALF)
        gate?.await()
        failure?.let { throw it }
        unexpected?.let { throw it }
        return page
    }

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit): OcrPage = page

    override fun newCaptureFile(): String = "capture-1.jpg"

    override suspend fun discard(source: String) {
        discarded += source
    }

    override suspend fun discardEarlierCaptures() = Unit

    override fun notices(): List<ThirdPartyNotice> = emptyList()
}

private class FakeScans(var result: ScanParse) : ScanRepository {
    val suggestCalls = mutableListOf<List<String>>()
    val queries = mutableListOf<List<TagQuery>>()

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse = result

    override suspend fun notes(sharedNote: String, rowNotes: List<String>) = rowNotes.map { ScanNote(it, false, true) }

    override fun sharedNoteMaxChars(): Int = MAX_SHARED

    override suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>> {
        suggestCalls += queries.map { it.note }
        this.queries += queries
        return queries.map { listOf(TagSuggestion(TAG_ID, TagReason.TagName)) }
    }

    override suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate> = emptyList()

    override suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?) =
        ScanTotals(rows.size, 0, 0, null, false)

    override suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense> = emptyList()

    override fun dollarCodes(): List<String> = emptyList()

    override suspend fun recentCurrencies(): List<String> = emptyList()
}

private class FakeSettings(initial: ScanSettings = ScanSettings()) : ScanSettingsRepository {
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

private class FakeNotifications : ScanNotifications {
    val events = mutableListOf<String>()

    override fun ready(rows: Int) {
        events += "ready:$rows"
    }

    override fun failed() {
        events += "failed"
    }

    override fun clear() {
        events += "clear"
    }
}

private const val HALF = 0.5f
private const val TAG_ID = 7L
private const val MAX_SHARED = 59
private const val SOURCE = "/cache/scan/capture-1.jpg"

@OptIn(ExperimentalCoroutinesApi::class)
class ScanSessionTest {
    private val images = FakeImages()
    private val scans = FakeScans(parse(listOf(row("CHKN ADOBO", 39_000), row("ICED TEA", 13_000))))
    private val settings = FakeSettings()
    private val notifications = FakeNotifications()
    private var clock = 0L

    private fun TestScope.session() =
        ScanSession(images, scans, settings, { "PHP" }, notifications, this) { clock.also { clock += STEP } }

    @Test
    fun `a scan reads, matches tags, ends ready and deletes the photo`() = runTest {
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        val ready = assertIs<ScanProgress.Ready>(session.progress.value)
        assertEquals(2, ready.result.parse.rows.size)
        assertEquals(listOf(TAG_ID), ready.result.suggestions[0].map { it.tagId })
        assertEquals(listOf(listOf("CHKN ADOBO", "ICED TEA")), scans.suggestCalls)
        assertTrue(SOURCE in images.discarded)
        assertEquals(listOf(ScanReader.Automatic), images.readers)
    }

    @Test
    fun `progress shows reading before the result`() = runTest {
        images.gate = CompletableDeferred()
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(ScanProgress.Reading(HALF), session.progress.value)
        images.gate?.complete(Unit)
        advanceUntilIdle()
        assertIs<ScanProgress.Ready>(session.progress.value)
    }

    @Test
    fun `no rows on an unreadable page is too blurry, otherwise no expenses found`() = runTest {
        scans.result = parse(emptyList(), listOf(ScanProblem.Unreadable, ScanProblem.NoRows))
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(ScanProgress.Failed(ScanFailure.Unreadable), session.progress.value)
        scans.result = parse(emptyList(), listOf(ScanProblem.NoRows))
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(ScanProgress.Failed(ScanFailure.NoRows), session.progress.value)
    }

    @Test
    fun `a reader failure is its error code and the photo is still deleted`() = runTest {
        images.failure = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(ScanProgress.Failed(ScanFailure.Error(ErrorCode.ScanReaderFailed)), session.progress.value)
        assertTrue(SOURCE in images.discarded)
    }

    @Test
    fun `any other exception from the reader ends in a reader failure, never a forever spinner`() = runTest {
        images.unexpected = IllegalArgumentException("degenerate corners")
        val handler = SupervisorJob()
        val session =
            ScanSession(images, scans, settings, {
                "PHP"
            }, notifications, CoroutineScope(coroutineContext + handler)) { 0L }
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(ScanProgress.Failed(ScanFailure.Error(ErrorCode.ScanReaderFailed)), session.progress.value)
        assertTrue(SOURCE in images.discarded)
        handler.cancel()
    }

    @Test
    fun `cancel goes back to idle and deletes the photo`() = runTest {
        images.gate = CompletableDeferred()
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        session.cancel()
        advanceUntilIdle()
        assertEquals(ScanProgress.Idle, session.progress.value)
        assertTrue(SOURCE in images.discarded)
    }

    @Test
    fun `a confirmation asks with its payee and its fee row as a fee`() = runTest {
        val fee = ScanRow(ScanRowKind.Service, "Fee · MARIA", "Fee · MARIA", 1_500, null, true, emptyList())
        scans.result =
            parse(listOf(row("Transfer · MARIA", 100_000), fee))
                .copy(confirmation = ScanConfirmation.Transfer, payee = "MARIA", storeName = null)
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(
            listOf(
                listOf(
                    TagQuery("Transfer · MARIA", "MARIA", TagRowKind.Item),
                    TagQuery("Fee · MARIA", "MARIA", TagRowKind.Fee),
                ),
            ),
            scans.queries,
        )
    }

    @Test
    fun `a receipt asks without a payee and its service charge as a service row`() = runTest {
        val service = ScanRow(ScanRowKind.Service, "SERVICE CHARGE", "SERVICE CHARGE", 4_700, null, true, emptyList())
        scans.result = parse(listOf(row("CHKN ADOBO", 39_000), service)).copy(payee = "IGNORED")
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(
            listOf(
                listOf(
                    TagQuery("CHKN ADOBO", null, TagRowKind.Item),
                    TagQuery("SERVICE CHARGE", null, TagRowKind.Service),
                ),
            ),
            scans.queries,
        )
    }

    @Test
    fun `with suggest tags off no history lookup runs`() = runTest {
        settings.state.value = ScanSettings(suggestTags = false, reader = ScanReader.Tiny)
        val session = session()
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        val ready = assertIs<ScanProgress.Ready>(session.progress.value)
        assertTrue(ready.result.suggestions.all { it.isEmpty() })
        assertTrue(scans.suggestCalls.isEmpty())
        assertEquals(listOf(ScanReader.Tiny), images.readers)
    }

    @Test
    fun `a notification comes only when nobody is watching, and take consumes the result`() = runTest {
        val session = session()
        session.watched = true
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertTrue("ready:2" !in notifications.events)
        session.watched = false
        session.start(SOURCE, ScanCrop.Full)
        advanceUntilIdle()
        assertTrue("ready:2" in notifications.events)
        val taken = session.take()
        assertEquals(2, taken?.parse?.rows?.size)
        assertNull(session.take())
        assertEquals(ScanProgress.Idle, session.progress.value)
    }

    @Test
    fun `test speed times the reading and the parsing apart`() = runTest {
        val speed = session().testSpeed(ScanReader.Small)
        assertEquals(STEP / NANOS_PER_MILLI, speed.readMillis)
        assertEquals(STEP / NANOS_PER_MILLI, speed.parseMillis)
        assertEquals(2, speed.rows)
    }

    private companion object {
        const val STEP = 1_500_000_000L
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
