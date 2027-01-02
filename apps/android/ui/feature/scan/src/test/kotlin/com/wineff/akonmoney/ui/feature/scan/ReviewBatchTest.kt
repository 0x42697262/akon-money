package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanParse
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRow
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.scan.review.PhotoPhase
import com.wineff.akonmoney.ui.feature.scan.review.ReviewEvent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewLoad
import com.wineff.akonmoney.ui.feature.scan.review.ReviewMessage
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val MANILA = ZoneId.of("Asia/Manila")
private val CLOCK = Clock.fixed(Instant.parse("2026-12-30T04:00:00Z"), MANILA)
private val TRANSFER_DATE: LocalDate = LocalDate.of(2026, 12, 29)
private const val RECEIPT_PHOTO = "/cache/scan/capture-1.jpg"
private const val TRANSFER_PHOTO = "content://media/picker/0/2"
private const val BLURRY_PHOTO = "/cache/scan/capture-3.jpg"
private const val FIRST = "photo-1"
private const val SECOND = "photo-2"
private const val THIRD = "photo-3"

private fun transferRow(name: String, minor: Long, kind: ScanRowKind = ScanRowKind.Item) =
    ScanRow(kind, name, name, minor, TRANSFER_DATE, included = true, flags = emptyList())

private fun transfer(): ScanParse = receipt(
    rows = listOf(
        transferRow("Transfer · PAG-IBIG MP2", 500_000),
        transferRow("Fee · PAG-IBIG MP2", 1_500, ScanRowKind.Service),
    ),
    total = null,
).copy(
    date = TRANSFER_DATE,
    time = null,
    storeName = null,
    confirmation = ScanConfirmation.Transfer,
    payee = "PAG-IBIG MP2",
    discountSeen = false,
    lines = emptyList(),
)

private class PhotoImages(private val inner: FakeImages = FakeImages()) : ScanImages by inner {
    val failing = mutableSetOf<String>()
    var gate: CompletableDeferred<Unit>? = null
    val discarded get() = inner.discarded

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        if (source == BLURRY_PHOTO) gate?.await()
        if (source in failing) throw DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        return OcrPage(if (source == TRANSFER_PHOTO) 2 else 1, 1, emptyList())
    }
}

private class PhotoScans(val inner: FakeScans) : ScanRepository by inner {
    var blurry = false

    override suspend fun parse(page: OcrPage, currencyCode: String): ScanParse = when {
        page.width == 2 -> transfer()
        blurry -> receipt(rows = emptyList()).copy(problems = listOf(ScanProblem.Unreadable))
        else -> inner.parse
    }
}

class ReviewBatchTest {
    private val dispatcher = StandardTestDispatcher()
    private val fake = FakeScans()
    private val scans = PhotoScans(fake)
    private val images = PhotoImages()
    private val settings = FakeSettings()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.session() = ScanSession(images, scans, settings, { "PHP" }, QuietNotifications, this) { 0L }

    private fun TestScope.read(session: ScanSession = session()): ScanSession {
        images.failing += BLURRY_PHOTO
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full, fromCamera = true)
        session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false)
        session.addPhoto(BLURRY_PHOTO, ScanCrop.Full, fromCamera = true)
        dispatcher.scheduler.advanceUntilIdle()
        return session
    }

    private fun TestScope.review(session: ScanSession, saved: SavedStateHandle = SavedStateHandle()): ReviewViewModel {
        val viewModel =
            ReviewViewModel(saved, session, scans, settings, fakeTags(), fakePreferences(), fakeCurrency(), CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.loaded(saved: SavedStateHandle = SavedStateHandle(), session: ScanSession = read()) =
        review(session, saved).also { advanceUntilIdle() }

    @Test
    fun `each photo is its own section with its own date, rows and note for every row`() = runTest(dispatcher) {
        val viewModel = loaded()
        val state = viewModel.state.value
        assertEquals(ReviewLoad.Content, state.load)
        assertTrue(state.several)
        assertEquals(listOf(FIRST, SECOND, THIRD), state.photos.map { it.key })
        assertEquals(listOf(PhotoPhase.Ready, PhotoPhase.Ready, PhotoPhase.Failed), state.photos.map { it.phase })
        assertEquals(ScanFailure.Error(ErrorCode.ScanReaderFailed), state.photos[2].failure)
        assertEquals(RECEIPT_DATE, state.photos[0].section?.headerDate)
        assertEquals(TRANSFER_DATE, state.photos[1].section?.headerDate)
        assertEquals(ScanConfirmation.Transfer, state.photos[1].confirmation)
        assertEquals("PAG-IBIG MP2", state.photos[1].name)
        assertEquals(7, state.savedCount)
        assertEquals(2, state.savingPhotos)
        assertEquals(state.rows.size, state.rows.map { it.id }.distinct().size)
        viewModel.setSharedNote("MP2", SECOND)
        advanceUntilIdle()
        val after = viewModel.state.value
        assertEquals("Kusina Verde", after.photos[0].section?.sharedNote)
        assertEquals("MP2", after.photos[1].section?.sharedNote)
    }

    @Test
    fun `one atomic save writes every checked row of every photo with its own note`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.setSharedNote("MP2", SECOND)
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.save()
            assertEquals(7, assertIs<ReviewEvent.Saved>(awaitItem()).expenses.size)
        }
        val drafts = fake.saved.single()
        assertEquals(7, drafts.size)
        assertEquals("Kusina Verde · CHKN ADOBO · 2 × ₱195", drafts.first().notes)
        assertEquals("MP2 · Transfer · PAG-IBIG MP2", drafts[5].notes)
        assertEquals(DraftAmount.Minor(500_000), drafts[5].amount)
        assertEquals(TRANSFER_DATE, drafts[5].spentAt.toLocalDate())
        advanceUntilIdle()
        assertTrue(BLURRY_PHOTO in images.discarded, "the photo kept for a retry is deleted after the save")
    }

    @Test
    fun `a failed save saves nothing from any photo`() = runTest(dispatcher) {
        fake.saveFailure = DomainError.Validation(ErrorCode.NoteTooLong(64), "note")
        val viewModel = loaded()
        viewModel.save()
        advanceUntilIdle()
        assertTrue(fake.saved.isEmpty())
        assertEquals(3, viewModel.state.value.photos.size)
    }

    @Test
    fun `a removed photo comes back with undo, and removing the last photo leaves the review`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.events.test {
            viewModel.removePhoto(SECOND)
            assertEquals(ReviewEvent.Message(ReviewMessage.PhotoRemoved, 2), awaitItem())
        }
        advanceUntilIdle()
        assertEquals(listOf(FIRST, THIRD), viewModel.state.value.photos.map { it.key })
        assertEquals(5, viewModel.state.value.savedCount)
        viewModel.undo()
        advanceUntilIdle()
        assertEquals(listOf(FIRST, SECOND, THIRD), viewModel.state.value.photos.map { it.key })
        viewModel.events.test {
            viewModel.removePhoto(THIRD)
            assertEquals(ReviewEvent.Message(ReviewMessage.PhotoRemoved, 3), awaitItem())
            viewModel.removePhoto(SECOND)
            assertEquals(ReviewEvent.Message(ReviewMessage.PhotoRemoved, 2), awaitItem())
            advanceUntilIdle()
            assertEquals(false, viewModel.state.value.several)
            viewModel.removePhoto(FIRST)
            assertEquals(ReviewEvent.Close, awaitItem())
        }
        advanceUntilIdle()
        assertEquals(ReviewLoad.Closed, viewModel.state.value.load)
    }

    @Test
    fun `skip drops a failed photo and the others still save`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.removePhoto(THIRD)
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(7, fake.saved.single().size)
    }

    @Test
    fun `retry reads a failed photo again and its rows join the review`() = runTest(dispatcher) {
        val viewModel = loaded()
        images.failing.clear()
        viewModel.retryPhoto(THIRD)
        advanceUntilIdle()
        val third = viewModel.state.value.photos[2]
        assertEquals(PhotoPhase.Ready, third.phase)
        val ids = third.section?.rows?.map { it.id }.orEmpty()
        assertEquals(6, ids.size)
        assertTrue(ids.all { it > 2_000_000L }, "$ids")
        assertEquals(12, viewModel.state.value.savedCount)
    }

    @Test
    fun `a photo that fails again stays failed and can be retried again`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.retryPhoto(THIRD)
        advanceUntilIdle()
        assertEquals(PhotoPhase.Failed, viewModel.state.value.photos[2].phase)
        images.failing.clear()
        viewModel.retryPhoto(THIRD)
        advanceUntilIdle()
        assertEquals(PhotoPhase.Ready, viewModel.state.value.photos[2].phase)
    }

    @Test
    fun `retake opens the camera or gallery for that card and the new photo replaces it`() = runTest(dispatcher) {
        val session = read()
        val viewModel = loaded(session = session)
        viewModel.events.test {
            viewModel.retakePhoto(THIRD)
            assertEquals(ReviewEvent.Navigate(Route.ScanCapture(ScanSource.Camera, THIRD)), awaitItem())
            viewModel.retakePhoto(SECOND)
            assertEquals(ReviewEvent.Navigate(Route.ScanCapture(ScanSource.Gallery, SECOND)), awaitItem())
        }
        session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false, target = THIRD)
        advanceUntilIdle()
        val third = viewModel.state.value.photos[2]
        assertEquals(PhotoPhase.Ready, third.phase)
        assertEquals(TRANSFER_DATE, third.section?.headerDate)
    }

    @Test
    fun `the review of several photos survives process death, and a retry then says the photo is gone`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = loaded(saved)
            first.setSharedNote("MP2", SECOND)
            first.togglePhoto(FIRST)
            advanceUntilIdle()
            val restored = review(session(), saved.afterProcessDeath())
            advanceUntilIdle()
            val state = restored.state.value
            assertEquals(listOf(FIRST, SECOND, THIRD), state.photos.map { it.key })
            assertEquals(true, state.photos[0].collapsed)
            assertEquals("MP2", state.photos[1].section?.sharedNote)
            assertTrue(state.photos.all { it.thumbnail == null }, "thumbnails live in memory only")
            restored.events.test {
                restored.retryPhoto(THIRD)
                assertEquals(ReviewEvent.Message(ReviewMessage.PhotoGone, 3), awaitItem())
            }
        }

    @Test
    fun `a photo read again when the app was closed is failed, not reading forever`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val session = read()
        val first = loaded(saved, session)
        images.failing.clear()
        images.gate = CompletableDeferred()
        first.retryPhoto(THIRD)
        advanceUntilIdle()
        assertEquals(PhotoPhase.Reading, first.state.value.photos[2].phase)
        val restored = review(session(), saved.afterProcessDeath())
        advanceUntilIdle()
        assertEquals(PhotoPhase.Failed, restored.state.value.photos[2].phase)
        images.gate?.complete(Unit)
    }

    @Test
    fun `a photo read again fails cleanly when a new scan replaces the session's photos`() = runTest(dispatcher) {
        val session = read()
        val viewModel = loaded(session = session)
        images.failing.clear()
        images.gate = CompletableDeferred()
        viewModel.retryPhoto(THIRD)
        advanceUntilIdle()
        assertEquals(PhotoPhase.Reading, viewModel.state.value.photos[2].phase)
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
        advanceUntilIdle()
        assertEquals(PhotoPhase.Failed, viewModel.state.value.photos[2].phase)
        images.gate?.complete(Unit)
    }

    @Test
    fun `one date for every row of one photo leaves the other photos alone`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.openSetDate(SECOND)
        viewModel.setYesterday()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(RECEIPT_DATE, state.photos[0].section?.headerDate)
        assertEquals(LocalDate.of(2026, 12, 29), state.photos[1].section?.headerDate)
    }

    @Test
    fun `a row added to a photo returns to that photo`() = runTest(dispatcher) {
        val viewModel = loaded()
        val key = viewModel.state.value.photos[1].section?.requestKey.orEmpty()
        viewModel.events.test {
            viewModel.addRow(SECOND)
            val route = assertIs<Route.AddExpense>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
            assertEquals(key, route.target?.requestKey)
            assertEquals(TRANSFER_DATE, route.seed.date)
            viewModel.onDraftResult(DraftResult(assertNotNull(route.target), ExpenseSeed(note = "Snacks"), 12_000))
        }
        advanceUntilIdle()
        val rows = viewModel.state.value.photos[1].section?.rows.orEmpty()
        assertEquals("Snacks", rows.last().title)
        assertTrue(rows.last().id in 1_000_000L until 2_000_000L)
    }

    @Test
    fun `duplicates are checked per row with each photo's own date`() = runTest(dispatcher) {
        fake.duplicateNotes =
            mapOf("Transfer · PAG-IBIG MP2" to expense(9, 500_000, "Transfer · PAG-IBIG MP2", TRANSFER_DATE))
        val viewModel = loaded()
        val state = viewModel.state.value
        assertEquals(1, state.duplicateCount)
        assertTrue(state.photos[1].section?.rows?.first()?.duplicate != null)
    }

    @Test
    fun `the layout setting picks sections or tabs`() = runTest(dispatcher) {
        settings.state.value = ScanSettings(layout = ScanReviewLayout.Tabs)
        val viewModel = loaded()
        assertEquals(ScanReviewLayout.Tabs, viewModel.state.value.layout)
    }
}
