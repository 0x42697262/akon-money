package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.ScanLineReason
import com.wineff.akonmoney.domain.model.ScanProblem
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.LocalSwipeDelete
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.scan.R

private val CardShape = RoundedCornerShape(16.dp)
private val BannerShape = RoundedCornerShape(12.dp)
private val BannerIconSize = 20.dp

@Stable
class ReviewActions(
    val onDiscard: () -> Unit = {},
    val onSelect: () -> Unit = {},
    val onAdjust: () -> Unit = {},
    val onEndSelection: () -> Unit = {},
    val onSelectAll: () -> Unit = {},
    val onSetTagForSelection: () -> Unit = {},
    val onSetCurrencyForSelection: () -> Unit = {},
    val onSharedNote: (String) -> Unit = {},
    val onOpenSharedNote: () -> Unit = {},
    val onRemoveSharedNote: () -> Unit = {},
    val onSetDate: () -> Unit = {},
    val onSkipAll: () -> Unit = {},
    val row: ReviewRowActions = ReviewRowActions(),
    val onAddRow: () -> Unit = {},
    val onAddLine: (Int) -> Unit = {},
    val onShowUntagged: () -> Unit = {},
    val onSave: () -> Unit = {},
    val photo: PhotoActions = PhotoActions(),
)

@Composable
fun ReviewContent(
    state: ReviewState,
    actions: ReviewActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    notUsedOpen: Boolean = false,
    scrollRequest: Int? = null,
    onScrolled: () -> Unit = {},
    initialPage: Int = 0,
) {
    Scaffold(
        modifier = modifier,
        topBar = { ReviewTopBar(state, actions) },
        bottomBar = { if (state.load == ReviewLoad.Content) SaveBar(state, actions) },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        when {
            state.load != ReviewLoad.Content -> LoadingScreen(Modifier.padding(padding))

            state.several && state.layout == ScanReviewLayout.Tabs ->
                ReviewTabs(state, actions, scrollRequest, onScrolled, Modifier.padding(padding), initialPage)

            state.several ->
                ReviewSections(state, actions, listState, scrollRequest, onScrolled, Modifier.padding(padding))

            else -> ReviewList(state, actions, listState, notUsedOpen, Modifier.padding(padding))
        }
    }
}

@Composable
private fun ReviewTopBar(state: ReviewState, actions: ReviewActions) {
    if (state.selecting) {
        TopAppBar(
            title = { Text(text = stringResource(R.string.review_title)) },
            navigationIcon = {
                IconButton(onClick = actions.onEndSelection) {
                    Icon(AkonIcons.Close, contentDescription = stringResource(R.string.scan_close))
                }
            },
            actions = {
                TextButton(onClick = actions.onSelectAll) { Text(text = stringResource(R.string.review_select_all)) }
                TextButton(
                    onClick = actions.onSetTagForSelection,
                    enabled = state.selectedCount > 0,
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_SELECT_TAG),
                ) { Text(text = stringResource(R.string.review_set_tag)) }
            },
        )
        return
    }
    TopAppBar(
        title = { Text(text = stringResource(R.string.review_title)) },
        navigationIcon = {
            IconButton(onClick = actions.onDiscard, modifier = Modifier.testTag(TestTags.SCAN_REVIEW_DISCARD)) {
                Icon(AkonIcons.Close, contentDescription = stringResource(R.string.review_discard_rows))
            }
        },
        actions = {
            IconButton(onClick = actions.onSelect, modifier = Modifier.testTag(TestTags.SCAN_REVIEW_SELECT)) {
                Icon(ScanIcons.Checklist, contentDescription = stringResource(R.string.review_select))
            }
            IconButton(onClick = actions.onAdjust) {
                Icon(AkonIcons.Settings, contentDescription = stringResource(R.string.review_adjust))
            }
        },
    )
}

@Composable
internal fun ReviewList(
    state: ReviewState,
    actions: ReviewActions,
    listState: LazyListState,
    notUsedOpen: Boolean,
    modifier: Modifier,
    footer: (@Composable () -> Unit)? = null,
) {
    var showNotUsed by rememberSaveable { mutableStateOf(notUsedOpen) }
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxWidth().testTag(TestTags.SCAN_REVIEW_LIST),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        item(key = HEADER_KEY) { HeaderCard(state, actions) }
        if (state.selecting) item(key = SELECTION_KEY) { SelectionBar(state, actions) }
        item(key = BANNERS_KEY) { Banners(state, actions) }
        if (state.rows.isEmpty()) item(key = EMPTY_KEY) { EmptyRows() }
        itemsIndexed(state.rows, key = { _, row -> row.id }) { _, row ->
            SwipeToDeleteBox(onDelete = { actions.row.onDelete(row.id) }, modifier = Modifier.animateItem()) {
                val menu = (state.dialog as? ReviewDialog.CurrencyMenu)?.takeIf { it.rowId == row.id }
                ReviewRowItem(
                    row,
                    state.selecting,
                    state.highlighted == row.id,
                    actions.row,
                    menu?.let { state.currencyChoices },
                )
            }
        }
        item(key = ADD_KEY) { AddRowFooter(actions) }
        if (state.notUsed.isNotEmpty()) {
            item(key = NOT_USED_KEY) {
                NotUsedSection(state.notUsed, showNotUsed, { showNotUsed = !showNotUsed }, actions.onAddLine)
            }
        }
        footer?.let { item(key = FOOTER_KEY) { it() } }
    }
}

@Composable
private fun HeaderCard(state: ReviewState, actions: ReviewActions) {
    val locale = currentLocale()
    Surface(
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.medium)) {
            state.headerDate?.let { date ->
                Text(
                    text = DateFormats.format(date, DateSkeleton.DayYear, locale),
                    style = MaterialTheme.typography.headlineSmall,
                )
            }
            Text(
                text = pluralStringResource(R.plurals.review_count, state.savedCount, state.savedCount, state.sumText),
                style = MaterialTheme.typography.titleMedium,
            )
            state.mainTotalText?.let { total ->
                Text(
                    text = stringResource(R.string.review_main_total, total),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            SharedNote(state, actions)
            TextButton(onClick = actions.onSetDate, modifier = Modifier.testTag(TestTags.SCAN_REVIEW_SET_DATE)) {
                Icon(ScanIcons.CalendarMonth, contentDescription = null, modifier = Modifier.size(BannerIconSize))
                Spacer(modifier = Modifier.size(MaterialTheme.padding.small))
                Text(text = stringResource(R.string.review_set_date))
            }
        }
    }
}

@Composable
internal fun SelectionBar(state: ReviewState, actions: ReviewActions) {
    Surface(
        shape = BannerShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
    ) {
        Row(
            modifier =
            Modifier.padding(start = MaterialTheme.padding.medium, end = MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pluralStringResource(R.plurals.review_selected, state.selectedCount, state.selectedCount),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            TextButton(
                onClick = actions.onSetCurrencyForSelection,
                enabled = state.selectedCount > 0,
                modifier = Modifier.testTag(TestTags.SCAN_REVIEW_SELECT_CURRENCY),
            ) { Text(text = stringResource(R.string.review_set_currency)) }
        }
    }
}

@Composable
private fun SharedNote(state: ReviewState, actions: ReviewActions) {
    if (!state.sharedNoteOpen) {
        TextButton(
            onClick = actions.onOpenSharedNote,
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_ADD_SHARED_NOTE),
        ) {
            Text(text = stringResource(R.string.review_add_shared_note))
        }
        return
    }
    OutlinedTextField(
        value = state.sharedNote,
        onValueChange = actions.onSharedNote,
        modifier =
        Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.medium).testTag(TestTags.SCAN_REVIEW_SHARED_NOTE),
        singleLine = true,
        label = { Text(text = stringResource(R.string.review_shared_note)) },
        trailingIcon = {
            IconButton(onClick = actions.onRemoveSharedNote) {
                Icon(AkonIcons.Close, contentDescription = stringResource(R.string.review_shared_note_remove))
            }
        },
        supportingText = state.sharedExample?.let { example ->
            { Text(text = stringResource(R.string.review_shared_note_example, example)) }
        },
    )
}

@Composable
private fun Banners(state: ReviewState, actions: ReviewActions) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        state.reconciliation?.let { info ->
            val text =
                if (info.matches) {
                    stringResource(R.string.review_rows_match, info.totalText)
                } else {
                    stringResource(
                        R.string.review_rows_differ,
                        info.rowsText,
                        info.totalText,
                        info.differenceText.orEmpty(),
                    )
                }
            Banner(if (info.matches) ScanIcons.CheckCircle else AkonIcons.Info, text)
        }
        if (state.discountSeen) Banner(AkonIcons.Info, stringResource(R.string.review_discount))
        if (state.duplicateCount > 0) {
            Banner(
                icon = ScanIcons.Warning,
                text = duplicateSummary(state),
                warm = true,
                action = stringResource(R.string.review_skip_all),
                onAction = actions.onSkipAll,
                actionTag = TestTags.SCAN_REVIEW_SKIP_ALL,
            )
        }
        state.problems.forEach { problem ->
            Banner(ScanIcons.Warning, stringResource(problemText(problem)), warm = true)
        }
    }
}

@Composable
internal fun duplicateSummary(state: ReviewState): String {
    val batch = state.batchDuplicateCount
    val saved = state.duplicateCount - batch
    return listOfNotNull(
        saved.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.review_duplicates, it, it) },
        batch.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.review_duplicates_batch, it, it) },
    ).joinToString(SENTENCE_SPACE)
}

@Composable
internal fun Banner(
    icon: ImageVector,
    text: String,
    warm: Boolean = false,
    action: String? = null,
    onAction: () -> Unit = {},
    actionTag: String = "",
) {
    val warn = MaterialTheme.akonColors.warn
    val container = if (warm) warn.copy(alpha = WARM_ALPHA) else MaterialTheme.colorScheme.surfaceContainerHigh
    val content = if (warm) warn else MaterialTheme.colorScheme.onSurfaceVariant
    Surface(shape = BannerShape, color = container, contentColor = content, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
            Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(BannerIconSize))
            Column(modifier = Modifier.weight(1f)) {
                Text(text = text, style = MaterialTheme.typography.bodyMedium)
                if (action != null) {
                    TextButton(
                        onClick = onAction,
                        contentPadding = PaddingValues(0.dp),
                        modifier = Modifier.testTag(actionTag),
                    ) { Text(text = action) }
                }
            }
        }
    }
}

internal fun problemText(problem: ScanProblem): Int = when (problem) {
    ScanProblem.Unreadable -> R.string.review_problem_unreadable
    ScanProblem.SeveralReceipts -> R.string.review_problem_several
    ScanProblem.AmbiguousSigns -> R.string.review_problem_signs
    ScanProblem.RowsAfterTotal -> R.string.review_problem_after_total
    ScanProblem.MoneyReceived -> R.string.review_problem_received
    ScanProblem.TransferFailed -> R.string.review_problem_failed
    ScanProblem.NotCompleted -> R.string.review_problem_not_completed
    ScanProblem.UnclearTransaction -> R.string.review_problem_unclear
    else -> R.string.review_problem_balances
}

@Composable
private fun EmptyRows() {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(text = stringResource(R.string.review_empty_title), style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringResource(R.string.review_empty_text),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun AddRowFooter(actions: ReviewActions) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium)) {
        OutlinedButton(
            onClick = actions.onAddRow,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_REVIEW_ADD_ROW),
        ) { Text(text = stringResource(R.string.review_add_row)) }
        val swipeOff = LocalSwipeDelete.current == SwipeDelete.Off
        Text(
            text =
            stringResource(if (swipeOff) R.string.review_gesture_hint_no_swipe else R.string.review_gesture_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = MaterialTheme.padding.small),
        )
    }
}

@Composable
internal fun NotUsedSection(lines: List<NotUsedLine>, open: Boolean, onToggle: () -> Unit, onAdd: (Int) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium)) {
        Row(
            modifier =
            Modifier.fillMaxWidth().clickable(onClick = onToggle).padding(vertical = MaterialTheme.padding.small)
                .testTag(TestTags.SCAN_REVIEW_NOT_USED),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = pluralStringResource(R.plurals.review_not_used, lines.size, lines.size),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier.weight(1f),
            )
            Icon(if (open) AkonIcons.ExpandMore else AkonIcons.ChevronRight, contentDescription = null)
        }
        if (open) {
            lines.forEach { line ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.extraSmall),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = line.label, style = MaterialTheme.typography.bodyMedium)
                        Text(
                            text = line.amountText + NOTE_DOT + stringResource(reasonText(line.reason)),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(
                        onClick = { onAdd(line.index) },
                        modifier = Modifier.testTag(TestTags.SCAN_REVIEW_NOT_USED_PREFIX + line.index),
                    ) { Text(text = stringResource(R.string.review_add_as_row)) }
                }
            }
        }
    }
}

private val REASON_TEXTS: Map<ScanLineReason, Int> =
    mapOf(
        ScanLineReason.Total to R.string.review_reason_total,
        ScanLineReason.Subtotal to R.string.review_reason_subtotal,
        ScanLineReason.VatBreakdown to R.string.review_reason_vat,
        ScanLineReason.Tender to R.string.review_reason_tender,
        ScanLineReason.Credit to R.string.review_reason_credit,
        ScanLineReason.ItemCount to R.string.review_reason_count,
        ScanLineReason.Discount to R.string.review_reason_discount,
        ScanLineReason.Balance to R.string.review_reason_balance,
        ScanLineReason.UnitPrice to R.string.review_reason_unit_price,
        ScanLineReason.Quantity to R.string.review_reason_quantity,
        ScanLineReason.Points to R.string.review_reason_points,
        ScanLineReason.Rounding to R.string.review_reason_rounding,
        ScanLineReason.Zero to R.string.review_reason_zero,
        ScanLineReason.Repeated to R.string.review_reason_repeated,
        ScanLineReason.Waived to R.string.review_reason_waived,
        ScanLineReason.StatusBar to R.string.review_reason_status_bar,
        ScanLineReason.Converted to R.string.review_reason_converted,
    )

internal fun reasonText(reason: ScanLineReason): Int = REASON_TEXTS.getValue(reason)

@Composable
private fun SaveBar(state: ReviewState, actions: ReviewActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(
            modifier =
            Modifier.fillMaxWidth().navigationBarsPadding().padding(MaterialTheme.padding.medium),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            if (state.untaggedCount > 0 && state.savedCount > 0) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .clickable(onClick = actions.onShowUntagged)
                        .testTag(TestTags.SCAN_REVIEW_UNTAGGED),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
                ) {
                    Icon(
                        ScanIcons.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.akonColors.warn,
                        modifier = Modifier.size(BannerIconSize),
                    )
                    Text(
                        text =
                        pluralStringResource(R.plurals.review_untagged, state.untaggedCount, state.untaggedCount),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.akonColors.warn,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = stringResource(R.string.review_show),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Button(
                onClick = actions.onSave,
                enabled = state.canSave,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_REVIEW_SAVE),
            ) {
                Text(
                    text =
                    if (state.several) {
                        val photos =
                            pluralStringResource(R.plurals.review_photo_count, state.savingPhotos, state.savingPhotos)
                        pluralStringResource(R.plurals.review_save_from, state.savedCount, state.savedCount, photos)
                    } else if (state.severalCurrencies) {
                        pluralStringResource(R.plurals.review_save_rows, state.savedCount, state.savedCount)
                    } else {
                        pluralStringResource(R.plurals.review_save, state.savedCount, state.savedCount, state.sumText)
                    },
                )
            }
        }
    }
}

private const val HEADER_KEY = "header"
private const val BANNERS_KEY = "banners"
private const val SELECTION_KEY = "selection"
private const val EMPTY_KEY = "empty"
private const val ADD_KEY = "add"
private const val NOT_USED_KEY = "not-used"
private const val FOOTER_KEY = "footer"
internal const val NOTE_DOT = " · "
private const val SENTENCE_SPACE = " "
internal const val LEADING_ITEMS = 2
internal const val WARM_ALPHA = 0.12f
