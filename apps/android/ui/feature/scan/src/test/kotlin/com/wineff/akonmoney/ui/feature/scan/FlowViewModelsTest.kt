package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanCorner
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanProgress
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureEvent
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureStep
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureViewModel
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingEvent
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingStep
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingViewModel
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningSettingsViewModel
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
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val PHOTO = "/cache/scan/capture-1.jpg"
private const val PICKED = "content://media/picker/0/1"
private const val SECOND_PHOTO = "/cache/scan/capture-2.jpg"
private const val TOLERANCE = 1e-5f

private class GatedImages(private val inner: FakeImages = FakeImages()) : ScanImages by inner {
    var gate: CompletableDeferred<Unit>? = null
    var failure: DomainError? = null
    var readProgress = 0.5f
    val started = mutableListOf<Pair<String, ScanCrop>>()
    val discarded get() = inner.discarded

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        started += source to crop
        onProgress(readProgress)
        gate?.await()
        failure?.let { throw it }
        return OcrPage(1, 1, emptyList())
    }

    override suspend fun preview(source: String, maxSide: Int): ScanPreview {
        failure?.let { throw it }
        return ScanPreview(2, 3, IntArray(6) { it })
    }
}

class FlowViewModelsTest {
    private val dispatcher = StandardTestDispatcher()
    private val images = GatedImages()
    private val scans = FakeScans()
    private val settings = FakeSettings()
    private var now = 0L
    private val clock =
        object : Clock() {
            override fun getZone() = ZoneOffset.UTC

            override fun withZone(zone: java.time.ZoneId?) = this

            override fun instant(): Instant = Instant.ofEpochMilli(now)
        }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.session() = ScanSession(images, scans, settings, { "PHP" }, QuietNotifications, this) { 0L }

    private fun TestScope.capture(
        source: ScanSource,
        session: ScanSession = session(),
        saved: SavedStateHandle = SavedStateHandle(),
        cameraAllowed: Boolean = true,
    ) = CaptureViewModel(saved, source, images, session, cameraAllowed)

    @Test
    fun `the camera starts at the viewfinder, or asks for the camera first`() = runTest(dispatcher) {
        assertEquals(CaptureStep.Camera, capture(ScanSource.Camera).state.value.step)
        val asking = capture(ScanSource.Camera, cameraAllowed = false)
        assertEquals(CaptureStep.Permission(denied = false), asking.state.value.step)
        asking.onPermission(false)
        advanceUntilIdle()
        assertEquals(CaptureStep.Permission(denied = true), asking.state.value.step)
        asking.onPermission(true)
        advanceUntilIdle()
        assertEquals(CaptureStep.Camera, asking.state.value.step)
    }

    @Test
    fun `a photo goes to the crop with the corners inset, and use starts the reading`() = runTest(dispatcher) {
        images.gate = CompletableDeferred()
        val session = session()
        val viewModel = capture(ScanSource.Camera, session)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        val crop = assertIs<CaptureStep.Crop>(viewModel.state.value.step)
        assertEquals(CaptureViewModel.defaultCorners(), crop.corners)
        viewModel.moveCorner(0, -0.5f, 0.1f)
        advanceUntilIdle()
        val moved = assertIs<CaptureStep.Crop>(viewModel.state.value.step).corners.first()
        assertEquals(ScanCorner(0f, ScanConstants.CROP_INSET + 0.1f), moved)
        viewModel.events.test {
            viewModel.use()
            assertEquals(CaptureEvent.Processing, awaitItem())
        }
        advanceUntilIdle()
        assertEquals(PHOTO, images.started.single().first)
        assertEquals(moved, images.started.single().second.corners.first())
        images.gate?.complete(Unit)
    }

    @Test
    fun `rotate turns the preview and keeps the corners on the paper`() = runTest(dispatcher) {
        val viewModel = capture(ScanSource.Camera)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        viewModel.rotate()
        advanceUntilIdle()
        val crop = assertIs<CaptureStep.Crop>(viewModel.state.value.step)
        assertEquals(1, crop.quarterTurns)
        assertEquals(3 to 2, crop.preview.width to crop.preview.height)
        CaptureViewModel.defaultCorners().zip(crop.corners).forEach { (expected, actual) ->
            assertEquals(expected.x, actual.x, TOLERANCE)
            assertEquals(expected.y, actual.y, TOLERANCE)
        }
    }

    @Test
    fun `retake deletes the camera photo, leaving deletes it too`() = runTest(dispatcher) {
        val viewModel = capture(ScanSource.Camera)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        viewModel.retake()
        advanceUntilIdle()
        assertEquals(CaptureStep.Camera, viewModel.state.value.step)
        assertEquals(listOf(PHOTO), images.discarded)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.leave()
            assertEquals(CaptureEvent.Close, awaitItem())
        }
        assertEquals(listOf(PHOTO, PHOTO), images.discarded)
    }

    @Test
    fun `the gallery opens the picker, a canceled pick closes, a picked photo is never deleted`() =
        runTest(dispatcher) {
            val viewModel = capture(ScanSource.Gallery)
            assertEquals(CaptureStep.Picking, viewModel.state.value.step)
            viewModel.onPicked(PICKED)
            advanceUntilIdle()
            assertIs<CaptureStep.Crop>(viewModel.state.value.step)
            viewModel.events.test {
                viewModel.retake()
                assertEquals(CaptureEvent.PickAgain, awaitItem())
                viewModel.onPicked(null)
                assertEquals(CaptureEvent.Close, awaitItem())
            }
            assertTrue(images.discarded.isEmpty())
        }

    @Test
    fun `an unreadable picked file shows its error with choose another photo, never a spinner`() = runTest(dispatcher) {
        images.failure = DomainError.Storage("io", code = ErrorCode.FileFailed)
        val viewModel = capture(ScanSource.Gallery)
        viewModel.onPicked(PICKED)
        advanceUntilIdle()
        assertEquals(CaptureStep.Failed(ErrorCode.FileFailed), viewModel.state.value.step)
        images.failure = null
        viewModel.events.test {
            viewModel.retake()
            assertEquals(CaptureEvent.PickAgain, awaitItem())
        }
        assertEquals(CaptureStep.Picking, viewModel.state.value.step)
    }

    @Test
    fun `a camera photo that cannot be opened is deleted`() = runTest(dispatcher) {
        images.failure = DomainError.Storage("io", code = ErrorCode.FileFailed)
        val viewModel = capture(ScanSource.Camera)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        assertEquals(CaptureStep.Failed(ErrorCode.FileFailed), viewModel.state.value.step)
        assertEquals(listOf(PHOTO), images.discarded)
    }

    @Test
    fun `a failed shutter shows the camera error and retake returns to the viewfinder`() = runTest(dispatcher) {
        val viewModel = capture(ScanSource.Camera)
        viewModel.onCaptureFailed()
        advanceUntilIdle()
        assertEquals(CaptureStep.Failed(null), viewModel.state.value.step)
        viewModel.retake()
        advanceUntilIdle()
        assertEquals(CaptureStep.Camera, viewModel.state.value.step)
    }

    @Test
    fun `a crop squeezed onto a line cannot be used`() = runTest(dispatcher) {
        val session = session()
        val viewModel = capture(ScanSource.Camera, session)
        viewModel.onCaptured(PHOTO)
        advanceUntilIdle()
        viewModel.moveCorner(1, -1f, 0f)
        viewModel.moveCorner(2, -1f, 0f)
        advanceUntilIdle()
        assertEquals(false, assertIs<CaptureStep.Crop>(viewModel.state.value.step).usable)
        viewModel.use()
        advanceUntilIdle()
        assertTrue(images.started.isEmpty())
    }

    @Test
    fun `a second photo replaces the first, which is deleted, and leaving deletes the second`() = runTest(dispatcher) {
        val viewModel = capture(ScanSource.Camera)
        viewModel.onCaptured(PHOTO)
        viewModel.onCaptured(SECOND_PHOTO)
        advanceUntilIdle()
        assertEquals(listOf(PHOTO), images.discarded)
    }

    @Test
    fun `a gallery photo is read as a gallery photo, a camera photo as a camera photo`() = runTest(dispatcher) {
        images.gate = CompletableDeferred()
        val session = session()
        val gallery = capture(ScanSource.Gallery, session)
        gallery.onPicked(PICKED)
        advanceUntilIdle()
        gallery.use()
        advanceUntilIdle()
        assertEquals(false, session.fromCamera)
        val camera = capture(ScanSource.Camera, session)
        camera.onCaptured(PHOTO)
        advanceUntilIdle()
        camera.use()
        advanceUntilIdle()
        assertEquals(true, session.fromCamera)
        images.gate?.complete(Unit)
    }

    @Test
    fun `try again reads from where the photo came from`() = runTest(dispatcher) {
        images.failure = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.start(PICKED, ScanCrop.Full, fromCamera = false)
        val viewModel = processing(session)
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.fromCamera)
        session.start(PHOTO, ScanCrop.Full, fromCamera = true)
        advanceUntilIdle()
        assertEquals(true, viewModel.state.value.fromCamera)
    }

    @Test
    fun `the crop survives process death`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = capture(ScanSource.Gallery, saved = saved)
        first.onPicked(PICKED)
        advanceUntilIdle()
        first.moveCorner(2, -0.1f, -0.1f)
        first.rotate()
        advanceUntilIdle()
        val before = assertIs<CaptureStep.Crop>(first.state.value.step)
        val restored = capture(ScanSource.Gallery, saved = saved.afterProcessDeath())
        advanceUntilIdle()
        val after = assertIs<CaptureStep.Crop>(restored.state.value.step)
        assertEquals(before.corners, after.corners)
        assertEquals(1, after.quarterTurns)
    }

    private fun TestScope.processing(session: ScanSession): ProcessingViewModel {
        val viewModel = ProcessingViewModel(session, clock)
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    @Test
    fun `processing shows the reading step and the time left, then opens the review`() = runTest(dispatcher) {
        images.gate = CompletableDeferred()
        val session = session()
        session.start(PHOTO, ScanCrop.Full, fromCamera = true)
        val viewModel = processing(session)
        viewModel.onVisible(true)
        now = 4_000
        advanceUntilIdle()
        val reading = viewModel.state.value
        assertEquals(ProcessingStep.Reading, reading.step)
        assertEquals(4, reading.secondsLeft)
        viewModel.events.test {
            images.gate?.complete(Unit)
            assertEquals(ProcessingEvent.OpenReview, awaitItem())
        }
    }

    @Test
    fun `a failure shows its state, and cancel or keep using the app leave the screen`() = runTest(dispatcher) {
        images.failure = DomainError.Storage("ort", code = ErrorCode.ScanReaderFailed)
        val session = session()
        session.start(PHOTO, ScanCrop.Full)
        val viewModel = processing(session)
        advanceUntilIdle()
        assertEquals(ScanFailure.Error(ErrorCode.ScanReaderFailed), viewModel.state.value.failure)
        viewModel.events.test {
            viewModel.keepUsingTheApp()
            assertEquals(ProcessingEvent.Background, awaitItem())
            assertEquals(false, session.watched)
            viewModel.cancel()
            assertEquals(ProcessingEvent.Canceled, awaitItem())
        }
        assertEquals(ScanProgress.Idle, session.progress.value)
    }

    @Test
    fun `test speed times the sample and shows the result`() = runTest(dispatcher) {
        val viewModel = ScanningSettingsViewModel(settings, session())
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.state.value.models.isEmpty())
        viewModel.setReader(ScanReader.Tiny)
        viewModel.setSuggestTags(false)
        viewModel.testSpeed()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(ScanReader.Tiny, state.settings.reader)
        assertEquals(false, state.settings.suggestTags)
        assertEquals(true, state.showResult)
        assertEquals(5, state.lastSpeed?.rows)
        viewModel.dismissResult()
        advanceUntilIdle()
        assertEquals(false, viewModel.state.value.showResult)
    }
}
