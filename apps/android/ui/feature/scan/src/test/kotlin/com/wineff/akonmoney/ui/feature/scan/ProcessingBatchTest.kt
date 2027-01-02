package com.wineff.akonmoney.ui.feature.scan

import app.cash.turbine.test
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.ui.feature.scan.processing.PhotoStatus
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingEvent
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingViewModel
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
import kotlin.test.assertTrue

private const val ONE = "/cache/scan/capture-1.jpg"
private const val TWO = "/cache/scan/capture-2.jpg"
private const val THREE = "/cache/scan/capture-3.jpg"

private class SteppedImages(private val inner: FakeImages = FakeImages()) : ScanImages by inner {
    val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
    var onRead: () -> Unit = {}
    val discarded get() = inner.discarded

    override suspend fun read(
        source: String,
        crop: ScanCrop,
        reader: ScanReader,
        onProgress: (Float) -> Unit,
    ): OcrPage {
        onProgress(HALF)
        gates[source]?.await()
        onRead()
        return OcrPage(1, 1, emptyList())
    }

    private companion object {
        const val HALF = 0.5f
    }
}

class ProcessingBatchTest {
    private val dispatcher = StandardTestDispatcher()
    private val images = SteppedImages()
    private val settings = FakeSettings(ScanSettings(detail = ScanDetail.Technical))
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

    private fun TestScope.session() =
        ScanSession(images, FakeScans(), settings, { "PHP" }, QuietNotifications, this) { now * NANOS_PER_MILLI }

    private fun TestScope.processing(session: ScanSession): ProcessingViewModel {
        val viewModel = ProcessingViewModel(session, clock, settings)
        backgroundScope.launch { viewModel.state.collect {} }
        return viewModel
    }

    private fun TestScope.three(): ScanSession {
        val session = session()
        session.startBatch(ONE, ScanCrop.Full)
        session.addPhoto(TWO, ScanCrop.Full)
        session.addPhoto(THREE, ScanCrop.Full)
        return session
    }

    @Test
    fun `after process death the reading screen says the reading stopped`() = runTest(dispatcher) {
        val viewModel = processing(session())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.lost)
    }

    @Test
    fun `several photos show each photo and the setting's detail, and never open the review by themselves`() =
        runTest(dispatcher) {
            val session = three()
            val viewModel = processing(session)
            viewModel.onVisible(true)
            viewModel.events.test {
                advanceUntilIdle()
                expectNoEvents()
                val state = viewModel.state.value
                assertTrue(state.done)
                assertEquals(ScanDetail.Technical, state.detail)
                assertEquals(listOf(1, 2, 3), state.photos.map { it.number })
                assertTrue(state.photos.all { it.status == PhotoStatus.Done })
                assertEquals(3 * 6, state.rowCount)
                viewModel.openReview()
                assertEquals(ProcessingEvent.OpenReview, awaitItem())
            }
        }

    @Test
    fun `the time left counts the photo being read and the photos still waiting`() = runTest(dispatcher) {
        images.gates[TWO] = CompletableDeferred()
        images.onRead = { now += PHOTO_MILLIS }
        val session = three()
        val viewModel = processing(session)
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(2, state.current)
        assertEquals(PhotoStatus.Reading, state.photos[1].status)
        assertTrue((state.secondsLeft ?: 0) >= PHOTO_MILLIS / MILLIS_PER_SECOND, "${state.secondsLeft}")
        images.gates.getValue(TWO).complete(Unit)
    }

    @Test
    fun `a waiting photo removed while reading comes back with undo`() = runTest(dispatcher) {
        images.gates[ONE] = CompletableDeferred()
        val session = three()
        val viewModel = processing(session)
        advanceUntilIdle()
        val third = viewModel.state.value.photos[2]
        assertTrue(third.removable)
        assertEquals(false, viewModel.state.value.photos[0].removable)
        viewModel.events.test {
            viewModel.remove(third.id)
            assertEquals(ProcessingEvent.Removed(third.id, 3), awaitItem())
        }
        advanceUntilIdle()
        assertEquals(listOf(1, 2), viewModel.state.value.photos.map { it.number })
        viewModel.undoRemove(third.id)
        advanceUntilIdle()
        assertEquals(listOf(1, 2, 3), viewModel.state.value.photos.map { it.number })
        images.gates.getValue(ONE).complete(Unit)
    }

    @Test
    fun `a removed photo whose Undo timed out is deleted and stays out`() = runTest(dispatcher) {
        images.gates[ONE] = CompletableDeferred()
        val session = three()
        val viewModel = processing(session)
        advanceUntilIdle()
        val third = viewModel.state.value.photos[2]
        viewModel.remove(third.id)
        viewModel.expireRemoval(third.id)
        advanceUntilIdle()
        assertTrue(THREE in images.discarded)
        viewModel.undoRemove(third.id)
        advanceUntilIdle()
        assertEquals(listOf(1, 2), viewModel.state.value.photos.map { it.number })
        images.gates.getValue(ONE).complete(Unit)
    }

    @Test
    fun `a finished photo says its tags came from your history when they did`() = runTest(dispatcher) {
        val viewModel = processing(three())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.photos.all { it.tagsFromHistory })
    }

    @Test
    fun `removing the only photo left cancels the scan`() = runTest(dispatcher) {
        images.gates[ONE] = CompletableDeferred()
        val session = session()
        session.startBatch(ONE, ScanCrop.Full)
        session.addPhoto(TWO, ScanCrop.Full)
        val viewModel = processing(session)
        advanceUntilIdle()
        viewModel.events.test {
            val second = viewModel.state.value.photos[1].id
            viewModel.remove(second)
            assertEquals(ProcessingEvent.Removed(second, 2), awaitItem())
            val first = viewModel.state.value.photos[0].id
            images.gates.getValue(ONE).complete(Unit)
            advanceUntilIdle()
            viewModel.remove(first)
            assertEquals(ProcessingEvent.Canceled, awaitItem())
        }
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val MILLIS_PER_SECOND = 1_000L
        const val PHOTO_MILLIS = 3_000L
    }
}
