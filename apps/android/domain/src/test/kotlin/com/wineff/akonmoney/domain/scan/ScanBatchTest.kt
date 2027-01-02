package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.OcrLine
import com.wineff.akonmoney.domain.model.OcrModel
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.OcrStats
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanReadability
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.ScanVat
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val FIRST = "/cache/scan/capture-1.jpg"
private const val SECOND = "content://media/picker/0/2"
private const val THIRD = "/cache/scan/capture-3.jpg"
private const val BLURRY = "/cache/scan/blurry.jpg"
private const val STATS_SIDE = 736
private const val STATS_THREADS = 4
private val STATS = OcrStats(1600, 2400, STATS_SIDE, 300, 900, 700, OcrModel.Small, STATS_THREADS)

private class BatchImages : ScanImages {
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    val failures = mutableMapOf<String, DomainError>()
    val pages = mutableMapOf<String, OcrPage>()
    val reads = mutableListOf<String>()
    val discarded = mutableListOf<String>()
    var reading = 0
    var mostAtOnce = 0

    override suspend fun preview(source: String, maxSide: Int) = ScanPreview(1, 1, IntArray(1))

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        reads += source
        reading++
        mostAtOnce = maxOf(mostAtOnce, reading)
        try {
            onProgress(HALF)
            gates[source]?.await()
            failures[source]?.let { throw it }
            return pages[source]
                ?: OcrPage(1, 1, listOf(OcrLine("A", 0.9, emptyList()), OcrLine("B", 0.7, emptyList())))
        } finally {
            reading--
        }
    }

    override suspend fun readSample(reader: ScanReader, onProgress: (Float) -> Unit) = OcrPage(1, 1, emptyList())

    override fun newCaptureFile(): String = FIRST

    override suspend fun discard(source: String) {
        discarded += source
    }

    override suspend fun discardEarlierCaptures() = Unit

    override fun notices(): List<ThirdPartyNotice> = emptyList()
}

private fun item(name: String, amount: Long) =
    ScanRow(ScanRowKind.Item, name, name, amount, null, included = true, flags = emptyList())

private fun parseOf(rows: List<ScanRow>, problems: List<ScanProblem> = emptyList()) = ScanParse(
    rows = rows,
    currencyCode = "PHP",
    date = null,
    time = null,
    storeName = null,
    totalMinor = null,
    totalPrinted = false,
    vat = ScanVat.NotPrinted,
    discountSeen = false,
    lines = emptyList(),
    problems = problems,
)

private class BatchScans : ScanRepository {
    var byLines: (OcrPage) -> ScanParse = { parseOf(listOf(item("ADOBO", 39_000))) }
    var readable: ScanReadability? = null

    override fun readability(page: OcrPage): ScanReadability? = readable

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse = byLines(page)

    override suspend fun notes(sharedNote: String, rowNotes: List<String>) = rowNotes.map { ScanNote(it, false, true) }

    override fun sharedNoteMaxChars(): Int = MAX_SHARED

    override suspend fun suggestTags(queries: List<TagQuery>, storeName: String?): List<List<TagSuggestion>> =
        queries.map { emptyList() }

    override suspend fun duplicates(queries: List<ScanDuplicateQuery>): List<ScanDuplicate> = emptyList()

    override suspend fun totals(rows: List<ScanAmount>, currencyCode: String, printedTotalMinor: Long?) =
        ScanTotals(rows.size, 0, 0, null, false)

    override suspend fun saveAll(drafts: List<ExpenseDraft>): List<Expense> = emptyList()

    override fun dollarCodes(): List<String> = emptyList()

    override suspend fun recentCurrencies(): List<String> = emptyList()
}

private class BatchSettings : ScanSettingsRepository {
    override fun settings(): Flow<ScanSettings> = MutableStateFlow(ScanSettings())

    override suspend fun setSuggestTags(enabled: Boolean) = Unit

    override suspend fun setReader(reader: ScanReader) = Unit

    override suspend fun setDetail(detail: ScanDetail) = Unit

    override suspend fun setLayout(layout: ScanReviewLayout) = Unit

    override fun modelCatalog(): List<ModelCatalogEntry> = emptyList()
}

private class Announcements : ScanNotifications {
    val events = mutableListOf<String>()

    override fun ready(rows: Int) {
        events += "ready:$rows"
    }

    override fun failed() {
        events += "failed"
    }

    override fun clear() = Unit
}

private const val HALF = 0.5f
private const val MAX_SHARED = 59
private const val STEP = 100_000_000L

@OptIn(ExperimentalCoroutinesApi::class)
class ScanBatchTest {
    private val images = BatchImages()
    private val scans = BatchScans()
    private val notifications = Announcements()
    private var clock = 0L

    private fun TestScope.session() = ScanSession(images, scans, BatchSettings(), { "PHP" }, notifications, this) {
        clock.also { clock += STEP }
    }

    private fun ScanSession.states() = batch.value.shown.map { it.state }

    @Test
    fun `several photos are read one after another, never two at once, each with its own result`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full, fromCamera = true)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val reading = session.states()
        assertEquals(ScanPhotoState.Reading(ScanStage.FindingText, HALF), reading[0])
        assertEquals(listOf(ScanPhotoState.Waiting, ScanPhotoState.Waiting), reading.drop(1))
        images.gates.getValue(FIRST).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(FIRST, SECOND, THIRD), images.reads)
        assertEquals(1, images.mostAtOnce)
        val results = session.states().map { assertIs<ScanPhotoState.Done>(it).result }
        assertEquals(3, results.map { it.id }.distinct().size)
        assertTrue(session.batch.value.finished)
        assertEquals(listOf(FIRST, SECOND, THIRD), images.discarded)
    }

    @Test
    fun `a failed photo keeps its reason and the others are still read`() = runTest {
        images.failures[SECOND] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        images.pages[THIRD] = OcrPage(1, 1, emptyList())
        scans.byLines = { page ->
            if (page.lines.isEmpty()) {
                parseOf(emptyList(), listOf(ScanProblem.Unreadable))
            } else {
                parseOf(listOf(item("ADOBO", 39_000), item("TEA", 8_500)))
            }
        }
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val states = session.states()
        assertIs<ScanPhotoState.Done>(states[0])
        assertEquals(ScanFailure.Error(ErrorCode.ScanReaderFailed), assertIs<ScanPhotoState.Failed>(states[1]).failure)
        assertEquals(ScanFailure.Unreadable, assertIs<ScanPhotoState.Failed>(states[2]).failure)
        assertEquals(listOf("ready:2"), notifications.events)
    }

    @Test
    fun `one notification for the whole batch, and failed only when no photo gave rows`() = runTest {
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        advanceUntilIdle()
        assertEquals(listOf("ready:2"), notifications.events)
        images.failures[THIRD] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        session.startBatch(THIRD, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(listOf("ready:2", "failed"), notifications.events)
    }

    @Test
    fun `each photo moves through its steps and keeps its timings, lines and mean confidence`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        images.pages[FIRST] =
            OcrPage(1, 1, listOf(OcrLine("A", 0.9, emptyList()), OcrLine("B", 0.7, emptyList())), STATS)
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        assertEquals(ScanPhotoState.Waiting, session.states().single())
        advanceUntilIdle()
        assertEquals(ScanPhotoState.Reading(ScanStage.FindingText, HALF), session.states().single())
        images.gates.getValue(FIRST).complete(Unit)
        advanceUntilIdle()
        val done = assertIs<ScanPhotoState.Done>(session.states().single())
        assertEquals(STATS, done.timings.ocr)
        assertEquals(2, done.timings.lines)
        assertEquals(0.8, done.timings.meanConfidence ?: 0.0, TOLERANCE)
        assertEquals(STEP / NANOS_PER_MILLI, done.timings.parseMillis)
        assertEquals(STEP / NANOS_PER_MILLI, done.timings.tagsMillis)
        assertTrue(done.millis > 0)
    }

    @Test
    fun `a waiting photo can be removed and put back, a photo being read cannot be removed`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val ids = session.batch.value.shown.map { it.id }
        assertFalse(session.remove(ids[0]))
        assertTrue(session.remove(ids[1]))
        assertTrue(session.remove(ids[2]))
        assertEquals(listOf(ids[0]), session.batch.value.shown.map { it.id })
        session.restore(ids[2])
        images.gates.getValue(FIRST).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(FIRST, THIRD), images.reads)
        assertEquals(listOf(ids[0], ids[2]), session.batch.value.shown.map { it.id })
        assertTrue(session.batch.value.finished)
        val taken = assertNotNull(session.takeBatch())
        assertEquals(listOf(ids[0], ids[2]), taken.map { it.id })
        advanceUntilIdle()
        assertTrue(SECOND in images.discarded)
    }

    @Test
    fun `a removed photo put back after the others are done is read too`() = runTest {
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        val second = session.batch.value.shown[1].id
        assertTrue(session.remove(second))
        advanceUntilIdle()
        assertTrue(session.batch.value.finished)
        session.restore(second)
        assertFalse(session.batch.value.finished)
        advanceUntilIdle()
        assertEquals(listOf(FIRST, SECOND), images.reads)
        assertTrue(session.batch.value.finished)
    }

    @Test
    fun `removing a finished photo leaves it out of the review`() = runTest {
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        advanceUntilIdle()
        val first = session.batch.value.shown[0].id
        assertTrue(session.remove(first))
        assertEquals(1, session.takeBatch()?.size)
        assertEquals(ScanProgress.Idle, session.progress.value)
        assertNull(session.takeBatch())
    }

    @Test
    fun `a failed photo is kept for retry until the review ends, and retry reads the same photo again`() = runTest {
        images.failures[BLURRY] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(BLURRY, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val failed = assertNotNull(session.takeBatch())[1]
        assertFalse(BLURRY in images.discarded)
        images.failures.remove(BLURRY)
        val retried = assertNotNull(session.retry(failed.id, TARGET))
        advanceUntilIdle()
        val followUp = session.batch.value.photos.single { it.id == retried }
        assertEquals(TARGET, followUp.target)
        assertIs<ScanPhotoState.Done>(followUp.state)
        assertTrue(session.batch.value.shown.isEmpty())
        assertEquals(listOf(FIRST, BLURRY, BLURRY), images.reads)
        assertTrue(BLURRY in images.discarded)
        session.release(retried)
        assertTrue(session.batch.value.photos.none { it.id == retried })
    }

    @Test
    fun `retry of a photo the session no longer has, after process death, says so`() = runTest {
        assertNull(session().retry(UNKNOWN_ID, TARGET))
    }

    @Test
    fun `a retaken photo is read into the card it replaces`() = runTest {
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        advanceUntilIdle()
        session.takeBatch()
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true, target = TARGET)
        advanceUntilIdle()
        val followUp = session.batch.value.photos.single { it.target == TARGET }
        assertIs<ScanPhotoState.Done>(followUp.state)
        assertEquals(ScanProgress.Idle, session.progress.value)
    }

    @Test
    fun `ending the review deletes the photos kept for retry, skip deletes one`() = runTest {
        images.failures[BLURRY] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        images.failures[THIRD] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.startBatch(BLURRY, ScanCrop.Full)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val taken = assertNotNull(session.takeBatch())
        session.skip(taken[0].id)
        advanceUntilIdle()
        assertEquals(listOf(BLURRY), images.discarded)
        session.end()
        advanceUntilIdle()
        assertEquals(listOf(BLURRY, THIRD), images.discarded)
        assertTrue(session.batch.value.photos.isEmpty())
    }

    @Test
    fun `cancel stops the batch and deletes every photo`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        session.cancel()
        advanceUntilIdle()
        assertTrue(FIRST in images.discarded)
        assertTrue(THIRD in images.discarded)
        assertEquals(listOf(FIRST), images.reads)
        assertTrue(session.batch.value.photos.isEmpty())
    }

    @Test
    fun `a new scan starts a new batch and deletes the photos of the last one`() = runTest {
        images.failures[BLURRY] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.startBatch(BLURRY, ScanCrop.Full)
        advanceUntilIdle()
        session.takeBatch()
        session.startBatch(FIRST, ScanCrop.Full)
        advanceUntilIdle()
        assertTrue(BLURRY in images.discarded)
        assertEquals(1, session.batch.value.shown.size)
    }

    @Test
    fun `a failed photo read alone is deleted at once, since nothing can read it again`() = runTest {
        images.failures[BLURRY] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        session().startBatch(BLURRY, ScanCrop.Full)
        advanceUntilIdle()
        assertTrue(BLURRY in images.discarded)
    }

    @Test
    fun `a failed first photo is kept while more photos are coming`() = runTest {
        images.failures[BLURRY] = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.startBatch(BLURRY, ScanCrop.Full, more = true)
        advanceUntilIdle()
        session.addPhoto(FIRST, ScanCrop.Full)
        advanceUntilIdle()
        assertFalse(BLURRY in images.discarded)
        assertEquals(2, session.batch.value.shown.size)
    }

    @Test
    fun `a removed waiting photo is deleted when its undo expires, and cannot come back`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        val third = session.batch.value.shown[1].id
        assertTrue(session.remove(third))
        session.expire(third)
        advanceUntilIdle()
        assertTrue(THIRD in images.discarded)
        session.restore(third)
        images.gates.getValue(FIRST).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(FIRST), images.reads)
        assertEquals(1, session.batch.value.shown.size)
    }

    @Test
    fun `each photo keeps its number when an earlier one is removed`() = runTest {
        images.gates[FIRST] = CompletableDeferred()
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full)
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        session.addPhoto(THIRD, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), session.batch.value.shown.map { it.number })
        assertTrue(session.remove(session.batch.value.shown[1].id))
        images.gates.getValue(FIRST).complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(1, 3), assertNotNull(session.takeBatch()).map { it.number })
    }

    @Test
    fun `a blurry photo keeps the median score and the blurry line of the rule`() = runTest {
        images.pages[BLURRY] = OcrPage(1, 1, listOf(OcrLine("A", 0.41, emptyList())), STATS)
        scans.byLines = { parseOf(emptyList(), listOf(ScanProblem.Unreadable)) }
        scans.readable = ScanReadability(MEDIAN, MINIMUM)
        val session = session()
        session.startBatch(BLURRY, ScanCrop.Full)
        advanceUntilIdle()
        val failed = assertIs<ScanPhotoState.Failed>(session.batch.value.shown.single().state)
        assertEquals(ScanFailure.Unreadable, failed.failure)
        assertEquals(MEDIAN, failed.timings?.median)
        assertEquals(MINIMUM, failed.timings?.unreadableBelow)
        assertEquals(STATS, failed.timings?.ocr)
    }

    @Test
    fun `a batch still collecting photos is never finished and never announced`() = runTest {
        val session = session()
        session.startBatch(FIRST, ScanCrop.Full, more = true)
        advanceUntilIdle()
        assertIs<ScanPhotoState.Done>(session.batch.value.shown.single().state)
        assertFalse(session.batch.value.finished)
        assertTrue(notifications.events.isEmpty())
        session.addPhoto(SECOND, ScanCrop.Full, fromCamera = false)
        advanceUntilIdle()
        assertTrue(session.batch.value.finished)
        assertEquals(listOf("ready:2"), notifications.events)
    }

    @Test
    fun `the thumbnail keeps the shape of the photo at a small size`() {
        val preview = ScanPreview(WIDE, TALL, IntArray(WIDE * TALL) { it })
        val small = preview.scaledTo(THUMB_SIDE)
        assertEquals(THUMB_SIDE / 2 to THUMB_SIDE, small.width to small.height)
        assertEquals(small.width * small.height, small.pixels.size)
        assertEquals(preview, preview.scaledTo(TALL))
    }

    private companion object {
        const val TARGET = "scan-photo-2"
        const val UNKNOWN_ID = 41L
        const val TOLERANCE = 1e-9
        const val NANOS_PER_MILLI = 1_000_000L
        const val WIDE = 100
        const val TALL = 200
        const val THUMB_SIDE = 96
        const val MEDIAN = 0.41
        const val MINIMUM = 0.5
    }
}
