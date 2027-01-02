package com.wineff.akonmoney.ui.feature.scan

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateChoice
import com.wineff.akonmoney.ui.feature.scan.review.ReviewLoad
import com.wineff.akonmoney.ui.feature.scan.review.ReviewRowUi
import com.wineff.akonmoney.ui.feature.scan.review.ReviewState
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SECOND_COPY = "/cache/scan/capture-7.jpg"
private const val SEQUENCES = 120
private const val STEPS = 14

private enum class Step { Check, Skip, Keep, SkipAll, DeleteRow, RemovePhoto, Undo }

class ReviewBatchPropertyTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.twoCopies(): ReviewViewModel {
        val images = PhotoImages()
        val scans = PhotoScans(FakeScans())
        val settings = FakeSettings()
        val session = ScanSession(images, scans, settings, { "PHP" }, QuietNotifications, this) { 0L }
        session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
        session.addPhoto(SECOND_COPY, ScanCrop.Full)
        advanceUntilIdle()
        val viewModel =
            ReviewViewModel(
                SavedStateHandle(),
                session,
                scans,
                settings,
                fakeTags(),
                fakePreferences(),
                fakeCurrency(),
                BATCH_CLOCK,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun ReviewRowUi.saved(): Boolean = included && duplicate?.choice != DuplicateChoice.Skipped

    private fun rowsByPhoto(state: ReviewState): List<List<ReviewRowUi>> =
        if (state.photos.size > 1) state.photos.map { it.section?.rows.orEmpty() } else listOf(state.rows)

    private fun check(state: ReviewState, trail: List<String>) {
        if (state.load != ReviewLoad.Content) return
        val rows = rowsByPhoto(state).flatten()
        val shownSaved = rows.count { it.saved() }
        assertTrue(shownSaved == state.savedCount, "a checked row without a current match is not saved: $trail")
        val photos = rowsByPhoto(state)
        if (photos.size < 2) return
        photos[0].forEach { first ->
            val second = photos[1].firstOrNull { it.title == first.title } ?: return@forEach
            if (first.included || second.included) {
                assertTrue(first.saved() || second.saved(), "no copy of \"${first.title}\" is saved: $trail")
            }
        }
    }

    private fun act(viewModel: ReviewViewModel, random: Random, trail: MutableList<String>) {
        val state = viewModel.state.value
        val rows = rowsByPhoto(state).flatten()
        val flagged = rows.filter { it.duplicate != null }
        val step = Step.entries[random.nextInt(Step.entries.size)]
        when (step) {
            Step.Check -> rows.randomOrNull(random)?.let {
                trail += "check ${it.id}"
                viewModel.toggleIncluded(it.id)
            }

            Step.Skip -> flagged.filter { it.duplicate?.choice == DuplicateChoice.Open }.randomOrNull(random)?.let {
                trail += "skip ${it.id}"
                viewModel.skipDuplicate(it.id)
            }

            Step.Keep -> flagged.randomOrNull(random)?.let {
                trail += "keep ${it.id}"
                viewModel.keepDuplicate(it.id)
            }

            Step.SkipAll -> {
                trail += "skip all"
                viewModel.skipAllDuplicates()
            }

            Step.DeleteRow -> rows.randomOrNull(random)?.let {
                trail += "delete ${it.id}"
                viewModel.deleteRow(it.id)
            }

            Step.RemovePhoto -> state.photos.takeIf { it.size > 1 }?.randomOrNull(random)?.let {
                trail += "remove ${it.key}"
                viewModel.removePhoto(it.key)
            }

            Step.Undo -> {
                trail += "undo"
                viewModel.undo()
            }
        }
    }

    @Test
    fun `for any choices across two copies, a checked row shown unflagged is saved and one copy survives`() =
        runTest(dispatcher) {
            repeat(SEQUENCES) { seed ->
                val random = Random(seed)
                val viewModel = twoCopies()
                val trail = mutableListOf("seed $seed")
                check(viewModel.state.value, trail)
                repeat(STEPS) {
                    act(viewModel, random, trail)
                    advanceUntilIdle()
                    check(viewModel.state.value, trail)
                }
            }
        }
}
