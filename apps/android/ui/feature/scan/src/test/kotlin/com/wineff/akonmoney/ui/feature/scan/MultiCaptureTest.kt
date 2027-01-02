package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanBatchLimits
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanNotifications
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureEvent
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureStep
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureViewModel
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SHOT = "/cache/scan/capture-1.jpg"
private const val TARGET = "scan-photo-3"

private class CountingImages(private val inner: FakeImages = FakeImages()) : ScanImages by inner {
    val started = mutableListOf<String>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        started += source
        gate?.await()
        return OcrPage(1, 1, emptyList())
    }
}

class MultiCaptureTest {
    private val dispatcher = StandardTestDispatcher()
    private val images = CountingImages()
    private val scans = FakeScans()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val announced = mutableListOf<String>()
    private val notifications =
        object : ScanNotifications {
            override fun ready(rows: Int) {
                announced += "ready:$rows"
            }

            override fun failed() {
                announced += "failed"
            }

            override fun clear() = Unit
        }

    private fun TestScope.session() = ScanSession(images, scans, FakeSettings(), { "PHP" }, notifications, this) { 0L }

    private fun TestScope.capture(
        source: ScanSource,
        session: ScanSession,
        saved: SavedStateHandle = SavedStateHandle(),
        target: String? = null,
    ) = CaptureViewModel(saved, source, images, session, cameraAllowed = true, target = target)

    private fun picked(count: Int) = (1..count).map { "content://media/picker/0/$it" }

    @Test
    fun `several gallery photos are cropped in turn and read one after another in one batch`() = runTest(dispatcher) {
        val session = session()
        val viewModel = capture(ScanSource.Gallery, session)
        viewModel.onPickedMany(picked(3))
        advanceUntilIdle()
        assertEquals(1 to 3, viewModel.state.value.position to viewModel.state.value.total)
        viewModel.use()
        advanceUntilIdle()
        assertIs<CaptureStep.Crop>(viewModel.state.value.step)
        assertEquals(2 to 3, viewModel.state.value.position to viewModel.state.value.total)
        viewModel.use()
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.use()
            assertEquals(CaptureEvent.Processing, awaitItem())
        }
        advanceUntilIdle()
        assertEquals(picked(3), images.started)
        assertEquals(3, session.batch.value.shown.size)
        assertTrue(session.batch.value.finished)
        assertTrue(session.batch.value.shown.all { it.thumbnail != null })
    }

    @Test
    fun `the gallery keeps at most ten photos`() = runTest(dispatcher) {
        val viewModel = capture(ScanSource.Gallery, session())
        viewModel.onPickedMany(picked(ScanBatchLimits.MAX_PHOTOS + 2))
        advanceUntilIdle()
        assertEquals(ScanBatchLimits.MAX_PHOTOS, viewModel.state.value.total)
    }

    @Test
    fun `take another reads the photo and returns to the camera, done opens the reading`() = runTest(dispatcher) {
        images.gate = CompletableDeferred()
        val session = session()
        val viewModel = capture(ScanSource.Camera, session)
        viewModel.onCaptured(SHOT)
        advanceUntilIdle()
        viewModel.takeAnother()
        advanceUntilIdle()
        assertEquals(CaptureStep.Camera, viewModel.state.value.step)
        assertEquals(1, viewModel.state.value.added)
        assertTrue(session.batch.value.collecting)
        assertEquals(listOf(SHOT), images.started)
        viewModel.onCaptured("/cache/scan/capture-2.jpg")
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.use()
            assertEquals(CaptureEvent.Processing, awaitItem())
        }
        assertFalse(session.batch.value.collecting)
        assertEquals(2, session.batch.value.shown.size)
        images.gate?.complete(Unit)
    }

    @Test
    fun `leaving the camera after take another still reads the photos taken`() = runTest(dispatcher) {
        val session = session()
        val viewModel = capture(ScanSource.Camera, session)
        viewModel.onCaptured(SHOT)
        advanceUntilIdle()
        viewModel.takeAnother()
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.leave()
            assertEquals(CaptureEvent.Processing, awaitItem())
        }
        advanceUntilIdle()
        assertTrue(session.batch.value.finished)
    }

    @Test
    fun `a retaken photo goes back to its review card, never a new batch`() = runTest(dispatcher) {
        val session = session()
        session.startBatch("/cache/scan/first.jpg", ScanCrop.Full)
        advanceUntilIdle()
        assertNotNull(session.takeBatch())
        val viewModel = capture(ScanSource.Camera, session, target = TARGET)
        viewModel.onCaptured(SHOT)
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canTakeAnother)
        viewModel.events.test {
            viewModel.use()
            assertEquals(CaptureEvent.Close, awaitItem())
        }
        advanceUntilIdle()
        assertEquals(TARGET, session.batch.value.photos.single().target)
    }

    @Test
    fun `the picked photos still to crop survive process death`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val session = session()
        val first = capture(ScanSource.Gallery, session, saved)
        first.onPickedMany(picked(3))
        advanceUntilIdle()
        first.use()
        advanceUntilIdle()
        val restored = capture(ScanSource.Gallery, session, saved.afterProcessDeath())
        advanceUntilIdle()
        assertIs<CaptureStep.Crop>(restored.state.value.step)
        assertEquals(2 to 3, restored.state.value.position to restored.state.value.total)
        assertEquals(1, restored.state.value.added)
    }

    @Test
    fun `photos handed over before the app was closed are named as gone, never silently dropped`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val first = capture(ScanSource.Gallery, session(), saved)
            first.onPickedMany(picked(3))
            advanceUntilIdle()
            first.use()
            advanceUntilIdle()
            val fresh = session()
            val restored = capture(ScanSource.Gallery, fresh, saved.afterProcessDeath())
            advanceUntilIdle()
            val state = restored.state.value
            assertEquals(1, state.lostPhotos)
            assertEquals(0, state.added)
            assertEquals(1 to 2, state.position to state.total)
            restored.use()
            advanceUntilIdle()
            restored.events.test {
                restored.use()
                assertEquals(CaptureEvent.Processing, awaitItem())
            }
            advanceUntilIdle()
            assertEquals(2, fresh.batch.value.shown.size)
            restored.dismissLost()
            advanceUntilIdle()
            assertEquals(0, restored.state.value.lostPhotos)
        }

    @Test
    fun `a photo taken before the app was closed is named as gone too`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = capture(ScanSource.Camera, session(), saved)
        first.onCaptured(SHOT)
        advanceUntilIdle()
        first.takeAnother()
        advanceUntilIdle()
        val restored = capture(ScanSource.Camera, session(), saved.afterProcessDeath())
        advanceUntilIdle()
        assertEquals(1, restored.state.value.lostPhotos)
        assertEquals(0, restored.state.value.added)
        assertEquals(CaptureStep.Camera, restored.state.value.step)
    }

    @Test
    fun `nothing is announced while the second picked photo is still being cropped`() = runTest(dispatcher) {
        val session = session()
        val viewModel = capture(ScanSource.Gallery, session)
        viewModel.onPickedMany(picked(2))
        advanceUntilIdle()
        viewModel.use()
        advanceUntilIdle()
        assertEquals(listOf(picked(2).first()), images.started)
        assertFalse(session.batch.value.finished)
        assertTrue(announced.isEmpty(), "$announced")
        viewModel.use()
        advanceUntilIdle()
        assertTrue(session.batch.value.finished)
        assertEquals(listOf("ready:12"), announced)
    }
}
