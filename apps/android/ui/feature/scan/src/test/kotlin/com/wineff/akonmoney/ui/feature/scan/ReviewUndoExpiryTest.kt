package com.wineff.akonmoney.ui.feature.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.scan.review.ReviewEvents
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35])
class ReviewUndoExpiryTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val images = PhotoImages()
    private val scans = PhotoScans(FakeScans())
    private val settings = FakeSettings()

    @After
    fun tearDown() = scope.cancel()

    private fun showReview(): ReviewViewModel {
        images.failing += BLURRY_PHOTO
        val session = ScanSession(images, scans, settings, { "PHP" }, QuietNotifications, scope) { 0L }
        composeRule.runOnIdle {
            session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
            session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false)
            session.addPhoto(BLURRY_PHOTO, ScanCrop.Full)
        }
        composeRule.waitForIdle()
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
        composeRule.setContent {
            AkonTheme {
                val snackbars = remember { SnackbarHostState() }
                Box {
                    SnackbarHost(snackbars)
                    ReviewEvents(viewModel, snackbars, rememberLazyListState()) {}
                }
            }
        }
        composeRule.waitForIdle()
        return viewModel
    }

    @Test
    fun `when the Undo snackbar times out the removed photo's file is deleted`() {
        val viewModel = showReview()
        composeRule.runOnIdle { viewModel.removePhoto(THIRD) }
        composeRule.onNodeWithText("Photo 3 removed").assertExists()
        assertFalse(BLURRY_PHOTO in images.discarded)
        composeRule.mainClock.advanceTimeBy(SNACKBAR_GONE_MILLIS)
        composeRule.waitForIdle()
        assertTrue(BLURRY_PHOTO in images.discarded)
    }

    @Test
    fun `Undo on the snackbar keeps the photo and its file`() {
        val viewModel = showReview()
        composeRule.runOnIdle { viewModel.removePhoto(THIRD) }
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.mainClock.advanceTimeBy(SNACKBAR_GONE_MILLIS)
        composeRule.waitForIdle()
        assertFalse(BLURRY_PHOTO in images.discarded)
    }

    @Test
    fun `a newer snackbar replacing the first never takes away the newer Undo`() {
        val viewModel = showReview()
        composeRule.runOnIdle { viewModel.removePhoto(THIRD) }
        composeRule.waitForIdle()
        composeRule.runOnIdle { viewModel.removePhoto(SECOND) }
        composeRule.onNodeWithText("Photo 2 removed").assertExists()
        assertTrue(BLURRY_PHOTO in images.discarded, "the first Undo is gone, so its photo's file is too")
        composeRule.onNodeWithText("Undo").performClick()
        composeRule.waitForIdle()
        assertEquals(listOf(FIRST, SECOND), viewModel.awaitPhotoKeys())
    }

    private fun ReviewViewModel.awaitPhotoKeys(): List<String> {
        var keys = emptyList<String>()
        val job = scope.launch { state.collect { state -> keys = state.photos.map { it.key } } }
        composeRule.waitForIdle()
        job.cancel()
        return keys
    }

    private companion object {
        const val SNACKBAR_GONE_MILLIS = 10_000L
    }
}
