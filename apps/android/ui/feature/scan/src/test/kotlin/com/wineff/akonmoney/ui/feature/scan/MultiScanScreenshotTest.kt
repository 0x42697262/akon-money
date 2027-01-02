package com.wineff.akonmoney.ui.feature.scan

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.OcrModel
import com.wineff.akonmoney.domain.model.OcrStats
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanStage
import com.wineff.akonmoney.domain.scan.ScanTimings
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureStep
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureViewModel
import com.wineff.akonmoney.ui.feature.scan.capture.CropActions
import com.wineff.akonmoney.ui.feature.scan.capture.CropContent
import com.wineff.akonmoney.ui.feature.scan.capture.CropPlace
import com.wineff.akonmoney.ui.feature.scan.processing.PhotoLabel
import com.wineff.akonmoney.ui.feature.scan.processing.PhotoStatus
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingActions
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingContent
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingPhotoUi
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingState
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateChoice
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateUi
import com.wineff.akonmoney.ui.feature.scan.review.PhotoActions
import com.wineff.akonmoney.ui.feature.scan.review.PhotoPhase
import com.wineff.akonmoney.ui.feature.scan.review.ReviewActions
import com.wineff.akonmoney.ui.feature.scan.review.ReviewContent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewLoad
import com.wineff.akonmoney.ui.feature.scan.review.ReviewPhotoUi
import com.wineff.akonmoney.ui.feature.scan.review.ReviewRowUi
import com.wineff.akonmoney.ui.feature.scan.review.ReviewState
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningActions
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningSettingsContent
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val LARGE_TEXT = 2f
private const val LARGE_QUALIFIERS = "w360dp-h1600dp-xhdpi"
private const val TALL = "w360dp-h1000dp-xhdpi"
private val SCAN_TODAY = LocalDate.of(2027, 1, 3)
private val JAN_2 = LocalDate.of(2027, 1, 2)
private val JAN_1 = LocalDate.of(2027, 1, 1)
private val DEC_30 = LocalDate.of(2026, 12, 30)
private val CC_PAYMENT = Tag(11, "CC Payment", "#5856D6", "Bills", false)
private val CREDIT_CARD = Tag(12, "Credit Card", "#AF52DE", "Bills", false)
private val MP2 = Tag(13, "MP2", "#34C759", "Savings", true)
private val SAVINGS = Tag(14, "Savings", "#30B0C7", "Savings", true)
private val BANK_FEES = Tag(15, "Bank Fees", "#8E8E93", "Bills", false)
private const val PAPER = -0x0b0b0c
private const val INK = -0xcccccd
private const val THUMB_WIDTH = 60
private const val THUMB_HEIGHT = 80

private fun paper(seed: Int): ScanPreview = ScanPreview(
    THUMB_WIDTH,
    THUMB_HEIGHT,
    IntArray(THUMB_WIDTH * THUMB_HEIGHT) { index ->
        val y = index / THUMB_WIDTH
        val x = index % THUMB_WIDTH
        if (y % (6 + seed) < 2 && x in 8 until THUMB_WIDTH - 8 - seed * 4) INK else PAPER
    },
)

private val DONE_TIMINGS =
    ScanTimings(OcrStats(1600, 2400, 736, 300, 900, 700, OcrModel.Small, 4), 38, 0.94, 100, 100)
private val BLURRY_TIMINGS =
    ScanTimings(OcrStats(1200, 1600, 736, 300, 700, 200, OcrModel.Small, 4), 3, 0.38, 20, null, 0.41, 0.5)
private val READING_OCR = OcrStats(1080, 2400, 736, 300, 800, 600, OcrModel.Small, 4)

private fun readingState(detail: ScanDetail) = ProcessingState(
    fraction = 0.36f,
    secondsLeft = 5,
    detail = detail,
    current = 2,
    photos =
    listOf(
        ProcessingPhotoUi(
            1,
            1,
            paper(0),
            PhotoStatus.Done,
            lines = 38,
            rows = 2,
            label = PhotoLabel(null, "Kusina Verde"),
            date = JAN_2,
            readMillis = 2_100,
            timings = DONE_TIMINGS,
            removable = true,
            tagsFromHistory = true,
        ),
        ProcessingPhotoUi(
            2,
            2,
            paper(1),
            PhotoStatus.Reading,
            stage = ScanStage.UnderstandingRows,
            lines = 14,
            secondsLeft = 1,
            timings = ScanTimings(READING_OCR, 14, null, null, null),
        ),
        ProcessingPhotoUi(3, 3, paper(2), PhotoStatus.Waiting, removable = true),
        ProcessingPhotoUi(4, 4, null, PhotoStatus.Waiting, removable = true),
    ),
)

private fun doneReading() = readingState(ScanDetail.Detailed).let { state ->
    state.copy(
        done = true,
        readCount = 3,
        failedCount = 1,
        rowCount = 5,
        photos =
        listOf(
            state.photos[0].copy(removable = false),
            state.photos[1].copy(
                status = PhotoStatus.Done,
                rows = 1,
                label = PhotoLabel(ScanConfirmation.Payment, "ZED"),
                date = JAN_1,
                readMillis = 1_600,
                lines = 14,
                removable = false,
                timings = ScanTimings(READING_OCR, 14, 0.92, 100, 100),
            ),
            state.photos[2].copy(
                status = PhotoStatus.Failed,
                failure = ScanFailure.Unreadable,
                removable = false,
                timings = BLURRY_TIMINGS,
            ),
            state.photos[3].copy(
                status = PhotoStatus.Done,
                rows = 2,
                label = PhotoLabel(ScanConfirmation.Transfer, "Pag-IBIG MP2"),
                date = DEC_30,
                readMillis = 1_800,
                lines = 22,
                removable = false,
            ),
        ),
    )
}

private fun row(id: Long, title: String, amount: String, date: LocalDate, tags: List<Tag>) = ReviewRowUi(
    id = id,
    title = title,
    kind = com.wineff.akonmoney.domain.model.ScanRowKind.Item,
    amountText = amount,
    date = date,
    dateGuess = false,
    showDate = false,
    included = true,
    flag = null,
    tags = tags,
    suggested = false,
    reason = null,
    newTag = null,
    duplicate = null,
    noteShortened = false,
    selected = false,
)

private fun section(key: String, date: LocalDate, sum: String, rows: List<ReviewRowUi>) = ReviewState(
    load = ReviewLoad.Content,
    requestKey = key,
    today = SCAN_TODAY,
    headerDate = date,
    savedCount = rows.size,
    sumText = sum,
    rows = rows,
    sharedNoteMax = 59,
)

internal fun batchState(layout: ScanReviewLayout = ScanReviewLayout.Sections): ReviewState {
    val first =
        section(
            "scan-1",
            JAN_2,
            "₱475.00",
            listOf(
                row(1, "Chicken Adobo", "₱390.00", JAN_2, listOf(EATING_OUT)),
                row(2, "Iced Tea", "₱85.00", JAN_2, listOf(EATING_OUT)),
            ),
        )
    val second =
        section(
            "scan-2",
            JAN_1,
            "₱8,186.13",
            listOf(row(1_000_001, "Payment · ZED", "₱8,186.13", JAN_1, listOf(CC_PAYMENT, CREDIT_CARD))),
        )
    val fourth =
        section(
            "scan-4",
            DEC_30,
            "₱5,015.00",
            listOf(
                row(3_000_001, "Transfer · Pag-IBIG MP2", "₱5,000.00", DEC_30, listOf(MP2, SAVINGS)),
                row(3_000_002, "Fee · Pag-IBIG MP2", "₱15.00", DEC_30, listOf(BANK_FEES, MP2)),
            ),
        )
    val photos =
        listOf(
            ReviewPhotoUi("photo-1", 1, paper(0), PhotoPhase.Ready, name = "Kusina Verde", section = first),
            ReviewPhotoUi(
                "photo-2",
                2,
                paper(1),
                PhotoPhase.Ready,
                confirmation = ScanConfirmation.Payment,
                name = "ZED",
                section = second,
            ),
            ReviewPhotoUi("photo-3", 3, paper(2), PhotoPhase.Failed, failure = ScanFailure.Unreadable),
            ReviewPhotoUi(
                "photo-4",
                4,
                null,
                PhotoPhase.Ready,
                confirmation = ScanConfirmation.Transfer,
                name = "Pag-IBIG MP2",
                section = fourth,
            ),
        )
    return ReviewState(
        load = ReviewLoad.Content,
        requestKey = "scan-1",
        today = SCAN_TODAY,
        savedCount = 5,
        sumText = "₱13,676.13",
        rows = first.rows + second.rows + fourth.rows,
        photos = photos,
        several = true,
        layout = layout,
        savingPhotos = 3,
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = TALL)
class MultiScanScreenshotTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun readingMinimal() = capture("reading-minimal") { Reading(readingState(ScanDetail.Minimal)) }

    @Test
    fun readingStandard() = capture("reading-standard") { Reading(readingState(ScanDetail.Standard)) }

    @Test
    fun readingDetailed() = capture("reading-detailed") { Reading(readingState(ScanDetail.Detailed)) }

    @Test
    fun readingDetailedDark() = capture("reading-detailed-dark", ThemeMode.Dark) {
        Reading(readingState(ScanDetail.Detailed))
    }

    @Test
    @Config(fontScale = LARGE_TEXT, qualifiers = LARGE_QUALIFIERS)
    fun readingDetailedLargeText() = capture("reading-detailed-200") { Reading(readingState(ScanDetail.Detailed)) }

    @Test
    fun readingTechnical() = capture("reading-technical") { Reading(readingState(ScanDetail.Technical)) }

    @Test
    fun readingTechnicalDark() = capture("reading-technical-dark", ThemeMode.Dark) {
        Reading(readingState(ScanDetail.Technical))
    }

    @Test
    @Config(fontScale = LARGE_TEXT, qualifiers = LARGE_QUALIFIERS)
    fun readingTechnicalLargeText() = capture("reading-technical-200") { Reading(readingState(ScanDetail.Technical)) }

    @Test
    fun readingDone() = capture("reading-done") { Reading(doneReading()) }

    @Test
    fun readingDoneMinimal() = capture("reading-done-minimal") {
        Reading(doneReading().copy(detail = ScanDetail.Minimal))
    }

    @Test
    fun readingOnePhoto() = capture("reading-one-photo") {
        val state = readingState(ScanDetail.Detailed)
        Reading(state.copy(current = 1, secondsLeft = 1, photos = listOf(state.photos[1].copy(number = 1))))
    }

    @Test
    fun readingLost() = capture("reading-lost") { Reading(ProcessingState(lost = true)) }

    @Test
    fun reviewSections() = capture("review-sections") { Review(batchState()) }

    @Test
    fun reviewSectionsDark() = capture("review-sections-dark", ThemeMode.Dark) { Review(batchState()) }

    @Test
    @Config(fontScale = LARGE_TEXT, qualifiers = LARGE_QUALIFIERS)
    fun reviewSectionsLargeText() = capture("review-sections-200") { Review(batchState()) }

    @Test
    fun reviewSectionsFolded() = capture("review-sections-folded") {
        val state = batchState()
        Review(state.copy(photos = state.photos.map { it.copy(collapsed = it.number == 1) }))
    }

    @Test
    fun reviewSectionsDuplicate() = capture("review-sections-duplicate") {
        Review(duplicateState())
    }

    @Test
    fun `a row only on another photo is summed up as also on another photo, not as already added`() {
        composeRule.setContent { AkonTheme { Review(duplicateState()) } }
        composeRule.onNodeWithText("1 row is also on another photo.").assertExists()
        composeRule.onAllNodesWithText("1 row looks already added.").assertCountEquals(0)
    }

    private fun duplicateState(): ReviewState {
        val state = batchState()
        val flagged =
            state.photos.map { photo ->
                if (photo.number != 2) {
                    photo
                } else {
                    val section = photo.section
                    val rows = section?.rows.orEmpty().map {
                        it.copy(duplicate = DuplicateUi(null, DuplicateChoice.Open, 1))
                    }
                    photo.copy(
                        section = section?.copy(
                            rows = rows,
                            duplicateCount = rows.size,
                            batchDuplicateCount = rows.size,
                        ),
                    )
                }
            }
        return state.copy(photos = flagged, duplicateCount = 1, batchDuplicateCount = 1)
    }

    @Test
    fun reviewTabs() = capture("review-tabs") { Review(batchState(ScanReviewLayout.Tabs)) }

    @Test
    fun reviewTabsDark() = capture("review-tabs-dark", ThemeMode.Dark) { Review(batchState(ScanReviewLayout.Tabs)) }

    @Test
    @Config(fontScale = LARGE_TEXT, qualifiers = LARGE_QUALIFIERS)
    fun reviewTabsLargeText() = capture("review-tabs-200") { Review(batchState(ScanReviewLayout.Tabs)) }

    @Test
    fun reviewTabsFailed() = capture("review-tabs-failed") {
        Review(batchState(ScanReviewLayout.Tabs), initialPage = 2)
    }

    @Test
    fun cropSecondOfThree() = capture("crop-position") {
        CropContent(crop(), ScanSource.Gallery, CropActions(), CropPlace(position = 2, total = 3))
    }

    @Test
    fun cropTakeAnother() = capture("crop-take-another") {
        CropContent(crop(), ScanSource.Camera, CropActions(), CropPlace(position = 2, total = 2, canTakeAnother = true))
    }

    @Test
    fun scanningSettings() = capture("settings-scanning-display") {
        ScanningSettingsContent(
            ScanningState(
                loaded = true,
                settings = ScanSettings(detail = ScanDetail.Technical, layout = ScanReviewLayout.Tabs),
            ),
            ScanningActions(),
            SnackbarHostState(),
        )
    }

    @Test
    fun `the cross on a waiting photo removes it`() {
        val removed = mutableListOf<Long>()
        composeRule.setContent {
            AkonTheme {
                ProcessingContent(
                    readingState(ScanDetail.Standard),
                    ProcessingActions(onRemove = {
                        removed +=
                            it
                    }),
                )
            }
        }
        composeRule.onNodeWithTag(TestTags.SCAN_PROCESSING_REMOVE_PREFIX + 3).performClick()
        assertEquals(listOf(3L), removed)
        composeRule.onNodeWithTag(TestTags.SCAN_PROCESSING_REMOVE_PREFIX + 2).assertDoesNotExist()
    }

    @Test
    fun `done reading opens the review`() {
        var opened = false
        composeRule.setContent {
            AkonTheme {
                ProcessingContent(
                    doneReading(),
                    ProcessingActions(onReview = {
                        opened =
                            true
                    }),
                )
            }
        }
        composeRule.onNodeWithTag(TestTags.SCAN_PROCESSING_REVIEW).performClick()
        assertEquals(true, opened)
    }

    @Test
    fun `a failed card offers retry, retake and skip, and the menu removes a photo`() {
        val calls = mutableListOf<String>()
        val actions =
            ReviewActions(
                photo =
                PhotoActions(
                    onRetry = { calls += "retry $it" },
                    onRetake = { calls += "retake $it" },
                    onRemove = { calls += "remove $it" },
                    onToggle = { calls += "toggle $it" },
                ),
            )
        composeRule.setContent { AkonTheme { ReviewContent(batchState(), actions, SnackbarHostState()) } }
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_RETRY_PREFIX + 3).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_RETAKE_PREFIX + 3).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_SKIP_PREFIX + 3).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_TOGGLE_PREFIX + 1).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_MENU_PREFIX + 2).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_REMOVE).performClick()
        assertEquals(
            listOf("retry photo-3", "retake photo-3", "remove photo-3", "toggle photo-1", "remove photo-2"),
            calls,
        )
    }

    @Test
    fun `the save button counts the expenses and the photos they come from`() {
        composeRule.setContent { AkonTheme { ReviewContent(batchState(), ReviewActions(), SnackbarHostState()) } }
        composeRule.onNodeWithText("Save 5 expenses from 3 photos").assertExists()
    }

    @Test
    fun `a tab opens its photo and its menu removes that photo`() {
        val removed = mutableListOf<String>()
        val actions = ReviewActions(photo = PhotoActions(onRemove = { removed += it }))
        composeRule.setContent {
            AkonTheme { ReviewContent(batchState(ScanReviewLayout.Tabs), actions, SnackbarHostState()) }
        }
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_TAB_PREFIX + 2).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Payment · ZED").assertExists()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_MENU_PREFIX + 2).performClick()
        composeRule.onNodeWithTag(TestTags.SCAN_REVIEW_PHOTO_REMOVE).performClick()
        assertEquals(listOf("photo-2"), removed)
    }

    @Test
    fun `the screen reader reads a photo's number once, not again for its thumbnail`() {
        composeRule.setContent { AkonTheme { Reading(readingState(ScanDetail.Standard)) } }
        composeRule.onAllNodesWithContentDescription("Photo 3").assertCountEquals(0)
        composeRule.onNodeWithText("Photo 3").assertExists()
    }

    @Test
    fun `a thumbnail without a photo keeps its number out of the screen reader too`() {
        composeRule.setContent { AkonTheme { Reading(readingState(ScanDetail.Standard)) } }
        composeRule.onAllNodesWithText("4").assertCountEquals(0)
        composeRule.onNodeWithText("Photo 4").assertExists()
    }

    @Test
    @Config(fontScale = LARGE_TEXT, qualifiers = LARGE_QUALIFIERS)
    fun `at 200 percent a row title breaks between words, never inside one`() {
        composeRule.setContent { AkonTheme { Review(batchState()) } }
        val node = composeRule.onNodeWithText("Payment · ZED").fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        val layout = layouts.single()
        val text = layout.layoutInput.text.text
        (0 until layout.lineCount - 1).forEach { line ->
            val end = layout.getLineEnd(line)
            val atSpace = text.getOrNull(end - 1)?.isWhitespace() == true || text.getOrNull(end)?.isWhitespace() == true
            assertTrue(atSpace, "line $line ends inside a word: \"${text.substring(0, end)}|${text.substring(end)}\"")
        }
    }

    @Test
    fun readingTechnicalDone() = capture("reading-technical-done") {
        Reading(doneReading().copy(detail = ScanDetail.Technical))
    }

    @Composable
    private fun Reading(state: ProcessingState) = ProcessingContent(state, ProcessingActions())

    @Composable
    private fun Review(state: ReviewState, initialPage: Int = 0) =
        ReviewContent(state, ReviewActions(), SnackbarHostState(), initialPage = initialPage)

    private fun crop(): CaptureStep.Crop = CaptureStep.Crop(paper(0), CaptureViewModel.defaultCorners(), 0)

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }
}
