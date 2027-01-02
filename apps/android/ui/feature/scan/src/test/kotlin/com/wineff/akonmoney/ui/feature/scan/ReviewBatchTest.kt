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
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateChoice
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

private const val SAME_RECEIPT = "/cache/scan/capture-9.jpg"
private const val THIRD_RECEIPT = "/cache/scan/capture-8.jpg"
private const val EDITED = 77_700L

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
            ReviewViewModel(saved, session, scans, settings, fakeTags(), fakePreferences(), fakeCurrency(), BATCH_CLOCK)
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

    private fun ids(viewModel: ReviewViewModel): List<Long> = viewModel.state.value.rows.map { it.id }

    private fun rowsOf(viewModel: ReviewViewModel, key: String) =
        viewModel.state.value.photos.first { it.key == key }.section?.rows.orEmpty()

    @Test
    fun `after an earlier photo is removed, a photo read again gets row ids of its own and edits change only it`() =
        runTest(dispatcher) {
            val viewModel = loaded()
            viewModel.removePhoto(FIRST)
            images.failing.clear()
            viewModel.retryPhoto(THIRD)
            advanceUntilIdle()
            assertEquals(ids(viewModel).size, ids(viewModel).distinct().size, "${ids(viewModel)}")
            val before = viewModel.state.value.savedCount
            viewModel.toggleIncluded(rowsOf(viewModel, SECOND).first().id)
            advanceUntilIdle()
            assertEquals(before - 1, viewModel.state.value.savedCount)
            val third = rowsOf(viewModel, THIRD).first().id
            viewModel.events.test {
                assertEquals(ReviewEvent.Message(ReviewMessage.PhotoRemoved, 1), awaitItem())
                viewModel.editRow(third)
                val route = assertIs<Route.NewExpenseForm>(assertIs<ReviewEvent.Navigate>(awaitItem()).route)
                viewModel.onDraftResult(
                    DraftResult(assertNotNull(route.target), route.seed.copy(note = "Edited"), EDITED),
                )
            }
            advanceUntilIdle()
            assertEquals("Edited", rowsOf(viewModel, THIRD).first().title)
            assertEquals(
                listOf("Transfer · PAG-IBIG MP2", "Fee · PAG-IBIG MP2"),
                rowsOf(viewModel, SECOND).map { it.title },
            )
        }

    @Test
    fun `a retaken photo never reuses another photo's row ids, nor a retried one's`() = runTest(dispatcher) {
        val session = read()
        val viewModel = loaded(session = session)
        viewModel.removePhoto(FIRST)
        session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false, target = THIRD)
        advanceUntilIdle()
        val first = ids(viewModel)
        assertEquals(first.size, first.distinct().size, "$first")
        session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false, target = THIRD)
        advanceUntilIdle()
        val again = rowsOf(viewModel, THIRD).map { it.id }
        assertTrue(again.none { it in first }, "$again reuses $first")
        assertEquals(ids(viewModel).size, ids(viewModel).distinct().size)
    }

    @Test
    fun `a row like a row of an earlier photo in the batch is flagged with that photo`() = runTest(dispatcher) {
        val session = session()
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
        session.addPhoto(SAME_RECEIPT, ScanCrop.Full)
        advanceUntilIdle()
        val viewModel = loaded(session = session)
        val state = viewModel.state.value
        assertTrue(rowsOf(viewModel, FIRST).all { it.duplicate == null })
        val flagged = rowsOf(viewModel, SECOND).filter { it.duplicate != null }
        assertEquals(rowsOf(viewModel, FIRST).filter { it.included }.map { it.title }, flagged.map { it.title })
        assertTrue(flagged.all { it.duplicate?.photoNumber == 1 && it.duplicate?.expense == null })
        assertEquals(5, state.duplicateCount)
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        viewModel.save()
        advanceUntilIdle()
        assertEquals(5, fake.saved.single().size)
    }

    private fun TestScope.copies(vararg sources: String): ReviewViewModel {
        val session = session()
        session.startBatch(sources.first(), ScanCrop.Full)
        sources.drop(1).forEach { session.addPhoto(it, ScanCrop.Full) }
        advanceUntilIdle()
        return loaded(session = session)
    }

    @Test
    fun `an unchecked earlier copy is no match, so the later copy is not flagged and skip all keeps it`() =
        runTest(dispatcher) {
            val viewModel = copies(RECEIPT_PHOTO, SAME_RECEIPT)
            rowsOf(viewModel, FIRST).filter { it.included }.forEach { viewModel.toggleIncluded(it.id) }
            advanceUntilIdle()
            assertTrue(rowsOf(viewModel, SECOND).all { it.duplicate == null }, "${rowsOf(viewModel, SECOND)}")
            viewModel.skipAllDuplicates()
            advanceUntilIdle()
            assertEquals(5, viewModel.state.value.savedCount)
        }

    @Test
    fun `a skipped copy is no match, so the next copy points at the copy that is kept`() = runTest(dispatcher) {
        val viewModel = copies(RECEIPT_PHOTO, SAME_RECEIPT, THIRD_RECEIPT)
        assertEquals(2, rowsOf(viewModel, THIRD).first().duplicate?.photoNumber)
        viewModel.skipDuplicate(rowsOf(viewModel, SECOND).first().id)
        advanceUntilIdle()
        assertEquals(1, rowsOf(viewModel, THIRD).first().duplicate?.photoNumber)
    }

    @Test
    fun `a skipped later copy is saved again once the copy it matched is unchecked`() = runTest(dispatcher) {
        val viewModel = copies(RECEIPT_PHOTO, SAME_RECEIPT)
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        assertEquals(5, viewModel.state.value.savedCount)
        rowsOf(viewModel, FIRST).filter { it.included }.forEach { viewModel.toggleIncluded(it.id) }
        advanceUntilIdle()
        assertTrue(rowsOf(viewModel, SECOND).all { it.duplicate == null })
        assertEquals(5, viewModel.state.value.savedCount)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(5, fake.saved.single().size)
    }

    @Test
    fun `a kept later copy goes back to open when its match goes away and comes back`() = runTest(dispatcher) {
        val viewModel = copies(RECEIPT_PHOTO, SAME_RECEIPT)
        val first = rowsOf(viewModel, FIRST).first().id
        val second = rowsOf(viewModel, SECOND).first().id
        viewModel.keepDuplicate(second)
        advanceUntilIdle()
        assertEquals(null, rowsOf(viewModel, SECOND).first().duplicate)
        viewModel.toggleIncluded(first)
        advanceUntilIdle()
        viewModel.toggleIncluded(first)
        advanceUntilIdle()
        assertEquals(DuplicateChoice.Open, rowsOf(viewModel, SECOND).first().duplicate?.choice)
    }

    @Test
    fun `choices restored after process death are kept until the matches are known`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val session = session()
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
        session.addPhoto(SAME_RECEIPT, ScanCrop.Full)
        advanceUntilIdle()
        val first = loaded(saved, session)
        first.skipAllDuplicates()
        advanceUntilIdle()
        val restored = review(session(), saved.afterProcessDeath())
        advanceUntilIdle()
        assertEquals(5, restored.state.value.savedCount)
        assertTrue(
            rowsOf(restored, SECOND).filter {
                it.included
            }.all { it.duplicate?.choice == DuplicateChoice.Skipped },
        )
    }

    @Test
    fun `skip all duplicates always keeps one copy of the same receipt`() = runTest(dispatcher) {
        val viewModel = copies(RECEIPT_PHOTO, SAME_RECEIPT, THIRD_RECEIPT)
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        viewModel.skipAllDuplicates()
        advanceUntilIdle()
        assertEquals(5, viewModel.state.value.savedCount)
        assertTrue(rowsOf(viewModel, FIRST).filter { it.included }.all { it.duplicate == null })
        viewModel.save()
        advanceUntilIdle()
        assertEquals(5, fake.saved.single().size)
    }

    @Test
    fun `a removed failed photo's file is deleted when its undo is gone, and kept while undo can bring it back`() =
        runTest(dispatcher) {
            val viewModel = loaded()
            viewModel.removePhoto(THIRD)
            advanceUntilIdle()
            viewModel.undo()
            advanceUntilIdle()
            assertTrue(BLURRY_PHOTO !in images.discarded)
            viewModel.removePhoto(THIRD)
            viewModel.toggleIncluded(rowsOf(viewModel, FIRST).first().id)
            advanceUntilIdle()
            assertTrue(BLURRY_PHOTO in images.discarded)
        }

    @Test
    fun `an Undo that times out deletes the removed photo's file`() = runTest(dispatcher) {
        val viewModel = loaded()
        viewModel.removePhoto(THIRD)
        viewModel.undoExpired()
        advanceUntilIdle()
        assertTrue(BLURRY_PHOTO in images.discarded)
        viewModel.undo()
        advanceUntilIdle()
        assertEquals(listOf(FIRST, SECOND), viewModel.state.value.photos.map { it.key })
    }

    @Test
    fun `a photo removed while reading leaves its number out, the others keep theirs`() = runTest(dispatcher) {
        val session = session()
        images.gates[RECEIPT_PHOTO] = CompletableDeferred()
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
        session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false)
        session.addPhoto(SAME_RECEIPT, ScanCrop.Full)
        advanceUntilIdle()
        assertTrue(session.remove(session.batch.value.shown[1].id))
        images.gates.getValue(RECEIPT_PHOTO).complete(Unit)
        advanceUntilIdle()
        val viewModel = loaded(session = session)
        assertEquals(listOf(1, 3), viewModel.state.value.photos.map { it.number })
        assertEquals(listOf(FIRST, THIRD), viewModel.state.value.photos.map { it.key })
    }

    @Test
    fun `the layout setting picks sections or tabs`() = runTest(dispatcher) {
        settings.state.value = ScanSettings(layout = ScanReviewLayout.Tabs)
        val viewModel = loaded()
        assertEquals(ScanReviewLayout.Tabs, viewModel.state.value.layout)
    }
}
