package com.wineff.akonmoney.ui.feature.scan

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ScanCorner
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.ui.core.components.AdaptiveSheetContent
import com.wineff.akonmoney.ui.core.components.LocalSwipeDelete
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.scan.capture.CameraOverlay
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureActions
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureFailedContent
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureStep
import com.wineff.akonmoney.ui.feature.scan.capture.CaptureViewModel
import com.wineff.akonmoney.ui.feature.scan.capture.CropActions
import com.wineff.akonmoney.ui.feature.scan.capture.CropContent
import com.wineff.akonmoney.ui.feature.scan.capture.PermissionContent
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingActions
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingContent
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingState
import com.wineff.akonmoney.ui.feature.scan.processing.ProcessingStep
import com.wineff.akonmoney.ui.feature.scan.review.AdjustContent
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyChoice
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyChoiceKind
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyMenuActions
import com.wineff.akonmoney.ui.feature.scan.review.CurrencyMenuItems
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateChoice
import com.wineff.akonmoney.ui.feature.scan.review.DuplicateUi
import com.wineff.akonmoney.ui.feature.scan.review.NewTagActions
import com.wineff.akonmoney.ui.feature.scan.review.NewTagContent
import com.wineff.akonmoney.ui.feature.scan.review.NotUsedLine
import com.wineff.akonmoney.ui.feature.scan.review.Reconciliation
import com.wineff.akonmoney.ui.feature.scan.review.ReviewActions
import com.wineff.akonmoney.ui.feature.scan.review.ReviewContent
import com.wineff.akonmoney.ui.feature.scan.review.ReviewDialog
import com.wineff.akonmoney.ui.feature.scan.review.ReviewLoad
import com.wineff.akonmoney.ui.feature.scan.review.ReviewRowUi
import com.wineff.akonmoney.ui.feature.scan.review.ReviewState
import com.wineff.akonmoney.ui.feature.scan.review.RowConversion
import com.wineff.akonmoney.ui.feature.scan.review.SelectionCurrencyContent
import com.wineff.akonmoney.ui.feature.scan.review.SetDateContent
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningActions
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningSettingsContent
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningState
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h1600dp-xhdpi"
private const val TALL_QUALIFIERS = "w360dp-h1300dp-xhdpi"
private val TODAY = LocalDate.of(2026, 12, 30)

private fun uiRow(
    id: Long,
    title: String,
    amount: String,
    kind: ScanRowKind = ScanRowKind.Item,
    included: Boolean = true,
    flag: ScanRowFlag? = null,
    tags: List<com.wineff.akonmoney.domain.model.Tag> = emptyList(),
    suggested: Boolean = false,
    duplicate: DuplicateUi? = null,
    selected: Boolean = false,
    dateGuess: Boolean = false,
    reason: TagReason? = null,
    newTag: String? = null,
) = ReviewRowUi(
    id = id,
    title = title,
    kind = kind,
    amountText = amount,
    date = if (dateGuess) TODAY else RECEIPT_DATE,
    dateGuess = dateGuess,
    showDate = dateGuess,
    included = included,
    flag = flag,
    tags = tags,
    suggested = suggested,
    reason = reason,
    newTag = newTag,
    duplicate = duplicate,
    noteShortened = false,
    selected = selected,
)

internal fun reviewState() = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-1",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 6,
    sumText = "₱1,234.00",
    reconciliation = Reconciliation("₱1,234.00", "₱1,214.00", "₱20.00", matches = false),
    sharedNote = "Kusina Verde",
    sharedNoteOpen = true,
    sharedNoteMax = 59,
    sharedExample = "Kusina Verde · CHKN ADOBO · 2 × ₱195",
    rows =
    listOf(
        uiRow(
            1,
            "CHKN ADOBO · 2 × ₱195",
            "₱390.00",
            tags = listOf(EATING_OUT),
            suggested = true,
            reason = TagReason.SameItem(PAST_DATE),
        ),
        uiRow(2, "PNCT CANTON", "₱245.00", tags = listOf(EATING_OUT)),
        uiRow(
            3,
            "ICED TEA · 2 × ₱65",
            "₱130.00",
            duplicate = DuplicateUi(expense(9, 13_000, "Iced tea", RECEIPT_DATE), DuplicateChoice.Open),
        ),
        uiRow(4, "BALANCE 1,500.00", "₱1,500.00", included = false, flag = ScanRowFlag.MaybeBalance),
        uiRow(
            5,
            "SVC CHG",
            "₱100.00",
            kind = ScanRowKind.Service,
            tags = listOf(TAXES),
            suggested = true,
            reason = TagReason.TagName,
        ),
        uiRow(6, "VAT 12%", "₱121.50", kind = ScanRowKind.Tax, included = false, flag = ScanRowFlag.VatInside),
    ),
    notUsed =
    listOf(
        NotUsedLine(0, "TOTAL", "₱1,214.00", ScanLineReason.Total),
        NotUsedLine(1, "CASH", "₱1,500.00", ScanLineReason.Tender),
        NotUsedLine(2, "MEMBER DISC", "-₱20.00", ScanLineReason.Discount),
    ),
    discountSeen = true,
    problems = listOf(ScanProblem.PossibleBalances),
    duplicateCount = 1,
    untaggedCount = 1,
)

internal fun currencyState() = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-3",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 5,
    sumText = "₱394.00 + $15.49 + ¥1,200 + €118.00",
    severalCurrencies = true,
    mainTotalText = "₱9,185.20",
    rows =
    listOf(
        uiRow(1, "Grab", "₱245.00"),
        uiRow(2, "Netflix", "$15.49").copy(conversion = RowConversion.Exact("₱899.00")),
        uiRow(3, "Spotify", "₱149.00"),
        uiRow(4, "Steam", "¥1,200").copy(conversion = RowConversion.AtRate("₱446.40", RECEIPT_DATE)),
        uiRow(5, "Hotel Paris", "€118.00").copy(conversion = RowConversion.AtRate("₱7,445.80", null)),
    ),
)

internal fun dollarState() = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-4",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 3,
    sumText = "$16.50 + S$2.20",
    severalCurrencies = true,
    mainTotalText = "₱1,054.52",
    rows =
    listOf(
        uiRow(1, "Burger", "$12.50").copy(
            conversion = RowConversion.AtRate("₱726.88", RECEIPT_DATE),
            unsureDollar = true,
        ),
        uiRow(
            2,
            "Fries",
            "$4.00",
        ).copy(conversion = RowConversion.AtRate("₱232.60", RECEIPT_DATE), unsureDollar = true),
        uiRow(3, "Teh tarik", "S$2.20").copy(
            conversion = RowConversion.AtRate("₱95.04", RECEIPT_DATE),
            unsureInherited = true,
        ),
    ),
)

private val FOUND_CHOICES =
    listOf(
        CurrencyChoice("EUR", "€", CurrencyChoiceKind.Found, selected = true),
        CurrencyChoice("PHP", "₱", CurrencyChoiceKind.Main, selected = false),
        CurrencyChoice("USD", "$", CurrencyChoiceKind.Recent, selected = false),
        CurrencyChoice("JPY", "¥", CurrencyChoiceKind.Recent, selected = false),
    )

private val DOLLAR_CHOICES =
    listOf(
        CurrencyChoice("USD", "$", CurrencyChoiceKind.MostUsedDollar, selected = true),
        CurrencyChoice("SGD", "S$", CurrencyChoiceKind.Dollar, selected = false),
        CurrencyChoice("AUD", "A$", CurrencyChoiceKind.Dollar, selected = false),
        CurrencyChoice("HKD", "HK$", CurrencyChoiceKind.Dollar, selected = false),
    )

private val SELECTION_CHOICES =
    listOf(
        CurrencyChoice("PHP", "₱", CurrencyChoiceKind.Main, selected = false),
        CurrencyChoice("USD", "$", CurrencyChoiceKind.Recent, selected = false),
        CurrencyChoice("EUR", "€", CurrencyChoiceKind.Recent, selected = false),
        CurrencyChoice("JPY", "¥", CurrencyChoiceKind.Recent, selected = false),
    )

internal fun transferState(failed: Boolean = false) = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-2",
    today = TODAY,
    headerDate = if (failed) null else RECEIPT_DATE,
    savedCount = if (failed) 0 else 2,
    sumText = if (failed) "₱0.00" else "₱1,515.00",
    reconciliation = if (failed) null else Reconciliation("₱1,515.00", "₱1,515.00", "₱0.00", matches = true),
    rows =
    listOf(
        uiRow(
            1,
            "Transfer · MARIA SANTOS",
            "₱1,500.00",
            included = !failed,
            flag = ScanRowFlag.TransferFailed.takeIf { failed },
            newTag = "MARIA SANTOS".takeIf { !failed },
        ),
        uiRow(
            2,
            "Fee · MARIA SANTOS",
            "₱15.00",
            kind = ScanRowKind.Service,
            included = !failed,
            flag = ScanRowFlag.TransferFailed.takeIf { failed },
        ),
    ),
    notUsed =
    listOf(
        NotUsedLine(0, "Transfer Successful!", "₱1,500.00", ScanLineReason.Repeated),
        NotUsedLine(1, "Total Amount", "₱1,515.00", ScanLineReason.Total),
        NotUsedLine(2, "", "₱5.00", ScanLineReason.StatusBar),
    ),
    problems = listOfNotNull(ScanProblem.TransferFailed.takeIf { failed }),
    untaggedCount = if (failed) 0 else 2,
)

private val MP2 = Tag(20, "MP2", "#2E7D32", "Investment", false)
private val FEES = Tag(21, "Fees", "#546E7A", "Bills", false)
private val BANK_FEES = Tag(22, "Bank Fees", "#546E7A", "Banking", false)
private const val MP2_PAYEE = "Pag-IBIG MP2"
private const val LEARNED_FEES = 4

internal fun suggestionState(accepted: Boolean = false) = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-3",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 2,
    sumText = "₱5,015.00",
    rows =
    listOf(
        uiRow(
            1,
            "Transfer · $MP2_PAYEE",
            "₱5,000.00",
            tags = listOf(MP2),
            suggested = !accepted,
            reason = TagReason.TagName.takeIf { !accepted },
        ),
        uiRow(
            2,
            "Fee · $MP2_PAYEE",
            "₱15.00",
            kind = ScanRowKind.Service,
            tags = listOf(if (accepted) BANK_FEES else FEES),
            suggested = true,
            reason = if (accepted) TagReason.LearnedPayeeFee(MP2_PAYEE, LEARNED_FEES) else TagReason.TagName,
        ),
    ),
)

private val RENT = Tag(23, "Rent", "#8E6E53", "Bills", false)
private val FAMILY = Tag(24, "Family", "#AF52DE", "Giving", false)
internal val SET_TAGS = listOf(RENT, FAMILY)
private const val SET_PAYEE = "Zed Cruz"
private const val SET_USES = 7

internal val SET_DATE: LocalDate = LocalDate.of(2026, 12, 20)

internal fun setSuggestionState(
    reason: TagReason = TagReason.LearnedPayee(SET_PAYEE, SET_USES, set = true),
    tags: List<Tag> = SET_TAGS,
) = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-5",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 1,
    sumText = "₱9,000.00",
    rows =
    listOf(
        uiRow(
            1,
            "Transfer · $SET_PAYEE",
            "₱9,000.00",
            tags = tags,
            suggested = true,
            reason = reason,
        ),
    ),
)

internal fun newTagState() = ReviewState(
    load = ReviewLoad.Content,
    requestKey = "scan-4",
    today = TODAY,
    headerDate = RECEIPT_DATE,
    savedCount = 1,
    sumText = "₱749.00",
    rows = listOf(uiRow(1, "Payment · SPX Express", "₱749.00", newTag = "SPX Express")),
    untaggedCount = 1,
    categories = listOf("Food", "Bills", "Shopping", "Other"),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class ScanScreenshotTest {
    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun review() = capture("review") { ReviewContent(reviewState(), ReviewActions(), SnackbarHostState()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewLargeText() = capture("review-200") { ReviewContent(reviewState(), ReviewActions(), SnackbarHostState()) }

    @Test
    fun reviewSuggested() = capture("review-suggested") {
        ReviewContent(suggestionState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewSuggestedDark() = capture("review-suggested-dark", ThemeMode.Dark) {
        ReviewContent(suggestionState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewSuggestedLargeText() = capture("review-suggested-200") {
        ReviewContent(suggestionState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewSuggestedSetLargeText() = capture("review-suggested-set-200") {
        ReviewContent(setSuggestionState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewSuggestedSet() = capture("review-suggested-set") {
        ReviewContent(setSuggestionState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewSuggestedSameItemSet() = capture("review-suggested-same-item-set") {
        ReviewContent(setSuggestionState(TagReason.SameItem(SET_DATE)), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewAcceptedAndLearned() = capture("review-accepted") {
        ReviewContent(suggestionState(accepted = true), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewAcceptedAndLearnedDark() = capture("review-accepted-dark", ThemeMode.Dark) {
        ReviewContent(suggestionState(accepted = true), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewAcceptedAndLearnedLargeText() = capture("review-accepted-200") {
        ReviewContent(suggestionState(accepted = true), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewNewTag() = capture("review-new-tag") {
        ReviewContent(newTagState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewNewTagDark() = capture("review-new-tag-dark", ThemeMode.Dark) {
        ReviewContent(newTagState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewNewTagLargeText() = capture("review-new-tag-200") {
        ReviewContent(newTagState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun newTagSheet() = capture("sheet-new-tag") { NewTagSheet() }

    @Test
    fun newTagSheetDark() = capture("sheet-new-tag-dark", ThemeMode.Dark) { NewTagSheet() }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun newTagSheetLargeText() = capture("sheet-new-tag-200") { NewTagSheet() }

    @Composable
    private fun NewTagSheet() {
        AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) {
            NewTagContent(
                sheet = ReviewDialog.NewTag(1, "SPX Express", "Bills"),
                categories = newTagState().categories,
                actions = NewTagActions(),
            )
        }
    }

    @Test
    fun reviewTransfer() = capture("review-transfer") {
        ReviewContent(transferState(), ReviewActions(), SnackbarHostState(), notUsedOpen = true)
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewTransferLargeText() = capture("review-transfer-200") {
        ReviewContent(transferState(), ReviewActions(), SnackbarHostState(), notUsedOpen = true)
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewLongTitleBesideABadgeLargeText() = capture("review-badge-wrap-200") {
        ReviewContent(
            transferState().copy(
                rows = listOf(uiRow(1, "Transfer Fee", "₱15.00", kind = ScanRowKind.Service)),
                notUsed = emptyList(),
            ),
            ReviewActions(),
            SnackbarHostState(),
        )
    }

    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun reviewCurrencies() = capture("review-currencies") {
        ReviewContent(currencyState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun reviewCurrenciesDark() = capture("review-currencies-dark", ThemeMode.Dark) {
        ReviewContent(currencyState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewCurrenciesLargeText() = capture("review-currencies-200") {
        ReviewContent(currencyState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewBareDollar() = capture("review-dollar") {
        ReviewContent(dollarState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun reviewBareDollarDark() = capture("review-dollar-dark", ThemeMode.Dark) {
        ReviewContent(dollarState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun reviewBareDollarLargeText() = capture("review-dollar-200") {
        ReviewContent(dollarState(), ReviewActions(), SnackbarHostState())
    }

    @Test
    fun currencyMenu() = capture("menu-currency") { MenuCard(FOUND_CHOICES) }

    @Test
    fun currencyMenuDark() = capture("menu-currency-dark", ThemeMode.Dark) { MenuCard(FOUND_CHOICES) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun currencyMenuLargeText() = capture("menu-currency-200") { MenuCard(FOUND_CHOICES) }

    @Test
    fun dollarMenu() = capture("menu-currency-dollar") { MenuCard(DOLLAR_CHOICES) }

    @Test
    fun dollarMenuDark() = capture("menu-currency-dollar-dark", ThemeMode.Dark) { MenuCard(DOLLAR_CHOICES) }

    @Test
    fun selectionCurrencySheet() = capture("sheet-currency-selection") { SelectionSheet() }

    @Test
    fun selectionCurrencySheetDark() = capture("sheet-currency-selection-dark", ThemeMode.Dark) { SelectionSheet() }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun selectionCurrencySheetLargeText() = capture("sheet-currency-selection-200") { SelectionSheet() }

    @Composable
    private fun MenuCard(choices: List<CurrencyChoice>) {
        Box(modifier = Modifier.fillMaxSize()) { MenuSurface(choices) }
    }

    @Composable
    private fun MenuSurface(choices: List<CurrencyChoice>) {
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.surfaceContainer,
            shadowElevation = MENU_ELEVATION.dp,
            modifier = Modifier.padding(MENU_MARGIN.dp).width(MENU_WIDTH.dp),
        ) {
            Column(modifier = Modifier.padding(vertical = MENU_PADDING.dp)) {
                CurrencyMenuItems(choices, CurrencyMenuActions())
            }
        }
    }

    @Composable
    private fun SelectionSheet() {
        AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) {
            SelectionCurrencyContent(2, SELECTION_CHOICES, {}, {})
        }
    }

    @Test
    fun reviewTransferNotCompleted() = capture("review-transfer-not-completed") {
        val state = transferState(failed = true)
        ReviewContent(
            state.copy(
                rows = state.rows.map { it.copy(flag = ScanRowFlag.NotCompleted) },
                problems = listOf(ScanProblem.NotCompleted),
            ),
            ReviewActions(),
            SnackbarHostState(),
        )
    }

    @Test
    fun reviewTransferFailed() = capture("review-transfer-failed") {
        ReviewContent(transferState(failed = true), ReviewActions(), SnackbarHostState())
    }

    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun reviewNotUsedOpen() = capture("review-not-used") {
        val state = reviewState()
        ReviewContent(
            state.copy(
                rows = state.rows.takeLast(1),
                sharedNoteOpen = false,
                sharedExample = null,
                reconciliation = null,
            ),
            ReviewActions(),
            SnackbarHostState(),
            notUsedOpen = true,
        )
    }

    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun reviewSelecting() = capture("review-selecting") {
        val state = reviewState()
        ReviewContent(
            state.copy(
                selecting = true,
                selectedCount = 2,
                rows = state.rows.map { it.copy(selected = it.id in setOf(2L, 3L)) },
            ),
            ReviewActions(),
            SnackbarHostState(),
        )
    }

    @Test
    fun reviewNoDate() = capture("review-no-date") {
        val rows =
            listOf(
                uiRow(1, "Groceries", "₱1,200.00", dateGuess = true, tags = listOf(EATING_OUT)),
                uiRow(2, "Watsons", "₱1,500.00", dateGuess = true),
                uiRow(3, "", "₱2,300.00", dateGuess = true),
            )
        ReviewContent(
            ReviewState(
                load = ReviewLoad.Content,
                today = TODAY,
                savedCount = 3,
                sumText = "₱5,000.00",
                rows = rows,
                untaggedCount = 2,
            ),
            ReviewActions(),
            SnackbarHostState(),
        )
    }

    @Test
    fun reviewEmpty() = capture("review-empty") {
        ReviewContent(
            ReviewState(load = ReviewLoad.Content, today = TODAY, sumText = "₱0.00"),
            ReviewActions(),
            SnackbarHostState(),
        )
    }

    @Test
    fun setDateSheet() = capture("sheet-set-date") {
        AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) {
            SetDateContent({}, {}, {})
        }
    }

    @Test
    fun adjustSheet() = capture("sheet-adjust") {
        AdaptiveSheetContent(isTabletUi = false, enableImplicitDismiss = true, onDismissRequest = {}) {
            AdjustContent(suggestTags = true, onSuggestTags = {}, onDone = {})
        }
    }

    @Test
    fun processing() = capture("processing") {
        ProcessingContent(ProcessingState(ProcessingStep.Reading, 0.4f, 3), ProcessingActions())
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun processingLargeText() = capture("processing-200") {
        ProcessingContent(ProcessingState(ProcessingStep.Understanding, 0.95f, 1), ProcessingActions())
    }

    @Test
    fun processingBlurry() = capture("processing-blurry") {
        ProcessingContent(ProcessingState(failure = ScanFailure.Unreadable), ProcessingActions())
    }

    @Test
    fun processingNoRows() = capture("processing-no-rows") {
        ProcessingContent(ProcessingState(failure = ScanFailure.NoRows), ProcessingActions())
    }

    @Test
    fun processingFailed() = capture("processing-failed") {
        ProcessingContent(ProcessingState(failure = ScanFailure.Error(ErrorCode.ScanReaderFailed)), ProcessingActions())
    }

    @Test
    fun galleryPhotoUnreadable() = capture("capture-failed-gallery") {
        CaptureFailedContent(ScanSource.Gallery, ErrorCode.FileFailed, onRetry = {}, onClose = {})
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun shutterFailedLargeText() = capture("capture-failed-camera-200") {
        CaptureFailedContent(ScanSource.Camera, null, onRetry = {}, onClose = {})
    }

    @Test
    @Config(qualifiers = TALL_QUALIFIERS)
    fun reviewSwipeOffNoTags() = capture("review-swipe-off-no-tags") {
        CompositionLocalProvider(LocalSwipeDelete provides SwipeDelete.Off) {
            val state = reviewState()
            ReviewContent(
                state.copy(
                    rows = state.rows.take(2).map { it.copy(suggested = false) },
                    suggestTags = false,
                    sharedNoteOpen = false,
                    sharedExample = null,
                ),
                ReviewActions(),
                SnackbarHostState(),
            )
        }
    }

    @Test
    fun cameraPermission() = capture("camera-permission") { PermissionContent(denied = false, CaptureActions()) }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun cameraDeniedLargeText() = capture("camera-denied-200") { PermissionContent(denied = true, CaptureActions()) }

    @Test
    fun cameraOverlay() = capture("camera") {
        Surface(color = androidx.compose.ui.graphics.Color.Black, modifier = Modifier.fillMaxSize()) {
            CameraOverlay(CaptureActions())
        }
    }

    @Test
    fun crop() = capture("crop") {
        CropContent(
            CaptureStep.Crop(
                samplePreview(),
                listOf(
                    ScanCorner(0.18f, 0.1f),
                    ScanCorner(0.84f, 0.08f),
                    ScanCorner(0.88f, 0.92f),
                    ScanCorner(0.14f, 0.9f),
                ),
                0,
            ),
            ScanSource.Camera,
            CropActions(),
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun cropLargeText() = capture("crop-200") {
        CropContent(
            CaptureStep.Crop(CaptureViewModel.rotatedClockwise(samplePreview()), CaptureViewModel.defaultCorners(), 1),
            ScanSource.Gallery,
            CropActions(),
        )
    }

    @Test
    fun scanningSettings() = capture("settings-scanning") {
        ScanningSettingsContent(
            ScanningState(loaded = true, settings = ScanSettings(true, ScanReader.Automatic)),
            ScanningActions(),
            SnackbarHostState(),
        )
    }

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun scanningSpeedLargeText() = capture("settings-scanning-speed-200") {
        ScanningSettingsContent(
            ScanningState(
                loaded = true,
                settings = ScanSettings(false, ScanReader.Tiny),
                lastSpeed = ScanSpeed(2_400, 30, 9, 44),
                showResult = true,
            ),
            ScanningActions(),
            SnackbarHostState(),
        )
    }

    private fun samplePreview(): ScanPreview {
        val width = 90
        val height = 160
        val pixels =
            IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                val paper = x in 15..78 && y in 12..148
                val ink = paper && y % 9 == 0 && x in 20..72
                when {
                    ink -> PREVIEW_INK
                    paper -> PREVIEW_PAPER
                    else -> PREVIEW_TABLE
                }
            }
        return ScanPreview(width, height, pixels)
    }

    private fun capture(name: String, theme: ThemeMode = ThemeMode.Light, content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
            }
        }
    }

    private companion object {
        const val MENU_ELEVATION = 3
        const val MENU_MARGIN = 16
        const val MENU_WIDTH = 280
        const val MENU_PADDING = 8
        const val PREVIEW_INK = -0xcccccd
        const val PREVIEW_PAPER = -0x0b0b0c
        const val PREVIEW_TABLE = -0xa5a5a6
    }
}
