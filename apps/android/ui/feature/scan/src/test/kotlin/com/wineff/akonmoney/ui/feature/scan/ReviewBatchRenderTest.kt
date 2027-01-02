package com.wineff.akonmoney.ui.feature.scan

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.scan.review.ReviewActions
import com.wineff.akonmoney.ui.feature.scan.review.ReviewContent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewState
import com.wineff.akonmoney.ui.feature.scan.review.ReviewViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-xhdpi")
class ReviewBatchRenderTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val dispatcher = StandardTestDispatcher()
    private val images = PhotoImages()
    private val scans = PhotoScans(FakeScans())
    private val settings = FakeSettings()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun reviewAfterRemoveAndRetry(): ReviewState {
        var state = ReviewState()
        runTest(dispatcher) {
            images.failing += BLURRY_PHOTO
            val session = ScanSession(images, scans, settings, { "PHP" }, QuietNotifications, this) { 0L }
            session.startBatch(RECEIPT_PHOTO, ScanCrop.Full)
            session.addPhoto(TRANSFER_PHOTO, ScanCrop.Full, fromCamera = false)
            session.addPhoto(BLURRY_PHOTO, ScanCrop.Full)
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
            viewModel.removePhoto(FIRST)
            images.failing.clear()
            viewModel.retryPhoto(THIRD)
            advanceUntilIdle()
            state = viewModel.state.value
        }
        return state
    }

    @Test
    fun `after removing an earlier photo and reading a later one again, sections and tabs both draw every row`() {
        val state = reviewAfterRemoveAndRetry()
        assertEquals(listOf(SECOND, THIRD), state.photos.map { it.key })
        var layout by mutableStateOf(ScanReviewLayout.Sections)
        composeRule.setContent {
            AkonTheme { ReviewContent(state.copy(layout = layout), ReviewActions(), SnackbarHostState()) }
        }
        state.photos.flatMap { it.section?.rows.orEmpty() }.take(VISIBLE_ROWS).forEach { row ->
            composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_ROW_PREFIX + row.id).assertExists()
        }
        layout = ScanReviewLayout.Tabs
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PAGER).assertExists()
    }

    private companion object {
        const val VISIBLE_ROWS = 4
    }
}
