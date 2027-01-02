package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.scan.R
import com.wineff.akonmoney.ui.feature.scan.ScanThumbnail
import com.wineff.akonmoney.ui.feature.scan.ThumbnailSizes
import com.wineff.akonmoney.ui.feature.scan.processing.PhotoLabel
import com.wineff.akonmoney.ui.feature.scan.processing.labelText
import kotlinx.coroutines.launch

private val CardRadius = 16.dp
private val ErrorRadius = 14.dp
private val TabRadius = 10.dp
private val TabBorder = 1.dp
private val TabMinHeight = 48.dp
private val TopCard = RoundedCornerShape(topStart = CardRadius, topEnd = CardRadius)
private val BottomCard = RoundedCornerShape(bottomStart = CardRadius, bottomEnd = CardRadius)
private val WholeCard = RoundedCornerShape(CardRadius)
private val ErrorCard = RoundedCornerShape(ErrorRadius)
private val TabShape = RoundedCornerShape(TabRadius)
private const val JOIN = " · "
private const val BATCH_HEADER_KEY = "batch-header"
private const val BATCH_SELECTION_KEY = "batch-selection"
private const val HEAD_SUFFIX = "-head"
private const val FOOT_SUFFIX = "-foot"

@Stable
class PhotoActions(
    val onToggle: (String) -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onRetry: (String) -> Unit = {},
    val onRetake: (String) -> Unit = {},
    val onSetDate: (String) -> Unit = {},
    val onOpenNote: (String) -> Unit = {},
    val onNote: (String, String) -> Unit = { _, _ -> },
    val onRemoveNote: (String) -> Unit = {},
    val onAddRow: (String) -> Unit = {},
    val onAddLine: (Int, String) -> Unit = { _, _ -> },
)

internal fun ReviewActions.forPhoto(key: String): ReviewActions = ReviewActions(
    onDiscard = onDiscard,
    onSelect = onSelect,
    onAdjust = onAdjust,
    onEndSelection = onEndSelection,
    onSelectAll = onSelectAll,
    onSetTagForSelection = onSetTagForSelection,
    onSetCurrencyForSelection = onSetCurrencyForSelection,
    onSharedNote = { photo.onNote(key, it) },
    onOpenSharedNote = { photo.onOpenNote(key) },
    onRemoveSharedNote = { photo.onRemoveNote(key) },
    onSetDate = { photo.onSetDate(key) },
    onSkipAll = onSkipAll,
    row = row,
    onAddRow = { photo.onAddRow(key) },
    onAddLine = { photo.onAddLine(it, key) },
    onShowUntagged = onShowUntagged,
    onSave = onSave,
    photo = photo,
)

@Composable
internal fun ReviewSections(
    state: ReviewState,
    actions: ReviewActions,
    listState: LazyListState,
    scrollRequest: Int?,
    onScrolled: () -> Unit,
    modifier: Modifier,
) {
    LaunchedEffect(scrollRequest) {
        val rowId = scrollRequest?.let { state.rows.getOrNull(it)?.id } ?: return@LaunchedEffect
        val index = sectionIndexOf(state, rowId)
        if (index >= 0) listState.animateScrollToItem(index)
        onScrolled()
    }
    LazyColumn(state = listState, modifier = modifier.fillMaxWidth().testTag(TestTags.SCAN_REVIEW_LIST)) {
        item(key = BATCH_HEADER_KEY) { BatchHeader(state, actions) }
        if (state.selecting) item(key = BATCH_SELECTION_KEY) { SelectionBar(state, actions) }
        state.photos.forEach { photo -> photoItems(photo, state, actions) }
        item(key = FOOT_SUFFIX) { Box(modifier = Modifier.padding(bottom = MaterialTheme.padding.medium)) }
    }
}

private fun LazyListScope.photoItems(photo: ReviewPhotoUi, state: ReviewState, actions: ReviewActions) {
    val section = photo.section
    when {
        photo.phase == PhotoPhase.Reading -> item(key = photo.key) { ReadingCard(photo) }

        section == null -> item(key = photo.key) { FailedCard(photo, actions.photo, tab = false) }

        else -> {
            item(key = photo.key + HEAD_SUFFIX) { SectionHeader(photo, section, actions) }
            if (!photo.collapsed) {
                itemsIndexed(section.rows, key = { _, row -> row.id }) { _, row ->
                    CardSegment(shape = null) {
                        HorizontalDivider()
                        SwipeToDeleteBox(onDelete = { actions.row.onDelete(row.id) }) {
                            val menu = (state.dialog as? ReviewDialog.CurrencyMenu)?.takeIf { it.rowId == row.id }
                            ReviewRowItem(
                                row,
                                state.selecting,
                                state.highlighted == row.id,
                                actions.row,
                                menu?.let { state.currencyChoices },
                                container = MaterialTheme.colorScheme.surfaceContainer,
                            )
                        }
                    }
                }
                item(key = photo.key + FOOT_SUFFIX) { SectionFooter(photo, section, actions) }
            }
        }
    }
}

internal fun sectionIndexOf(state: ReviewState, rowId: Long): Int {
    var index = if (state.selecting) 2 else 1
    state.photos.forEach { photo ->
        val section = photo.section
        if (photo.phase == PhotoPhase.Reading || section == null) {
            index += 1
            return@forEach
        }
        index += 1
        if (photo.collapsed) return@forEach
        val position = section.rows.indexOfFirst { it.id == rowId }
        if (position >= 0) return index + position
        index += section.rows.size + 1
    }
    return -1
}

@Composable
private fun BatchHeader(state: ReviewState, actions: ReviewActions) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        val photos = pluralStringResource(R.plurals.review_photo_count, state.photos.size, state.photos.size)
        val count = pluralStringResource(R.plurals.review_count, state.savedCount, state.savedCount, state.sumText)
        Text(
            text = stringResource(R.string.review_batch_header, photos, count),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        state.mainTotalText?.let {
            Text(
                text = stringResource(R.string.review_main_total, it),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (state.duplicateCount > 0) {
            Banner(
                icon = ScanIcons.Warning,
                text = pluralStringResource(R.plurals.review_duplicates, state.duplicateCount, state.duplicateCount),
                warm = true,
                action = stringResource(R.string.review_skip_all),
                onAction = actions.onSkipAll,
                actionTag = TestTags.SCAN_REVIEW_SKIP_ALL,
            )
        }
    }
}

@Composable
private fun CardSegment(shape: Shape?, content: @Composable () -> Unit) {
    Box(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .background(MaterialTheme.colorScheme.surfaceContainer, shape ?: RoundedCornerShape(0.dp)),
    ) {
        Column { content() }
    }
}

@Composable
private fun SectionHeader(photo: ReviewPhotoUi, section: ReviewState, actions: ReviewActions) {
    Box(modifier = Modifier.padding(top = MaterialTheme.padding.medium)) {
        CardSegment(shape = if (photo.collapsed) WholeCard else TopCard) {
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(start = MaterialTheme.padding.medium, top = MaterialTheme.padding.small)
                    .testTag(TestTags.SCAN_REVIEW_PHOTO_PREFIX + photo.number),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                ScanThumbnail(photo.thumbnail, photo.number, ThumbnailSizes.Medium)
                Column(modifier = Modifier.weight(1f)) {
                    Text(text = photoTitle(photo), style = MaterialTheme.typography.titleSmall)
                    SectionSubtitle(photo, section, actions)
                }
                HeaderButtons(photo, actions.photo)
            }
            if (section.sharedNoteOpen) {
                OutlinedTextField(
                    value = section.sharedNote,
                    onValueChange = { actions.photo.onNote(photo.key, it) },
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = MaterialTheme.padding.medium)
                        .testTag(TestTags.SCAN_REVIEW_SHARED_NOTE),
                    singleLine = true,
                    label = { Text(text = stringResource(R.string.review_shared_note)) },
                    trailingIcon = {
                        IconButton(onClick = { actions.photo.onRemoveNote(photo.key) }) {
                            Icon(
                                AkonIcons.Close,
                                contentDescription = stringResource(R.string.review_shared_note_remove),
                            )
                        }
                    },
                )
            }
            SectionBanners(section)
            Box(modifier = Modifier.padding(bottom = MaterialTheme.padding.small))
        }
    }
}

@Composable
private fun HeaderButtons(photo: ReviewPhotoUi, actions: PhotoActions) {
    Column {
        PhotoMenu(photo, actions, withDate = true)
        IconButton(
            onClick = { actions.onToggle(photo.key) },
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_PHOTO_TOGGLE_PREFIX + photo.number),
        ) {
            Icon(
                if (photo.collapsed) AkonIcons.ChevronRight else AkonIcons.ExpandMore,
                contentDescription =
                stringResource(
                    if (photo.collapsed) R.string.review_photo_unfold else R.string.review_photo_fold,
                    photo.number,
                ),
            )
        }
    }
}

@Composable
private fun SectionSubtitle(photo: ReviewPhotoUi, section: ReviewState, actions: ReviewActions) {
    val locale = currentLocale()
    val parts =
        listOfNotNull(
            section.headerDate?.let { DateFormats.format(it, DateSkeleton.Day, locale) },
            pluralStringResource(R.plurals.review_photo_rows, section.savedCount, section.savedCount),
        )
    val link = stringResource(R.string.review_photo_note)
    val primary = MaterialTheme.colorScheme.primary
    val text =
        buildAnnotatedString {
            append(parts.joinToString(JOIN))
            if (!section.sharedNoteOpen) {
                append(JOIN)
                withLink(
                    LinkAnnotation.Clickable(
                        tag = photo.key,
                        styles = TextLinkStyles(SpanStyle(color = primary)),
                    ) { actions.photo.onOpenNote(photo.key) },
                ) { append(link) }
            }
        }
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(TestTags.SCAN_REVIEW_PHOTO_NOTE_PREFIX + photo.number),
    )
}

@Composable
private fun SectionBanners(section: ReviewState) {
    val notices = section.problems
    val reconciliation = section.reconciliation?.takeIf { !it.matches }
    if (notices.isEmpty() && reconciliation == null) return
    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        reconciliation?.let { info ->
            Banner(
                AkonIcons.Info,
                stringResource(
                    R.string.review_rows_differ,
                    info.rowsText,
                    info.totalText,
                    info.differenceText.orEmpty(),
                ),
            )
        }
        notices.forEach { Banner(ScanIcons.Warning, stringResource(problemText(it)), warm = true) }
    }
}

@Composable
private fun SectionFooter(photo: ReviewPhotoUi, section: ReviewState, actions: ReviewActions) {
    var showNotUsed by rememberSaveable(photo.key) { mutableStateOf(false) }
    CardSegment(shape = BottomCard) {
        HorizontalDivider()
        TextButton(
            onClick = { actions.photo.onAddRow(photo.key) },
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.small),
        ) {
            Text(text = stringResource(R.string.review_add_row))
        }
        if (section.notUsed.isNotEmpty()) {
            NotUsedSection(section.notUsed, showNotUsed, { showNotUsed = !showNotUsed }) { index ->
                actions.photo.onAddLine(index, photo.key)
            }
        }
    }
}

@Composable
private fun PhotoMenu(photo: ReviewPhotoUi, actions: PhotoActions, withDate: Boolean) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_PHOTO_MENU_PREFIX + photo.number),
        ) {
            Icon(AkonIcons.MoreVert, contentDescription = stringResource(R.string.review_photo_menu, photo.number))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (withDate && photo.section != null) {
                DropdownMenuItem(
                    text = { Text(text = stringResource(R.string.review_photo_set_date)) },
                    onClick = {
                        open = false
                        actions.onSetDate(photo.key)
                    },
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_PHOTO_SET_DATE),
                )
            }
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.review_photo_remove)) },
                onClick = {
                    open = false
                    actions.onRemove(photo.key)
                },
                modifier = Modifier.testTag(TestTags.SCAN_REVIEW_PHOTO_REMOVE),
            )
        }
    }
}

@Composable
private fun photoTitle(photo: ReviewPhotoUi): String {
    val label = labelText(PhotoLabel(photo.confirmation, photo.name))
    return if (label == null) {
        stringResource(R.string.review_photo_title_alone, photo.number)
    } else {
        stringResource(R.string.review_photo_title, photo.number, label)
    }
}

@Composable
private fun FailedCard(photo: ReviewPhotoUi, actions: PhotoActions, tab: Boolean) {
    val text =
        when (photo.failure) {
            ScanFailure.Unreadable ->
                if (tab) {
                    stringResource(R.string.review_tab_failed_blurry)
                } else {
                    stringResource(R.string.review_photo_failed_blurry, photo.number)
                }

            ScanFailure.NoRows ->
                if (tab) {
                    stringResource(R.string.review_tab_failed_no_rows)
                } else {
                    stringResource(R.string.review_photo_failed_no_rows, photo.number)
                }

            else ->
                if (tab) {
                    stringResource(
                        R.string.review_tab_failed,
                    )
                } else {
                    stringResource(R.string.review_photo_failed, photo.number)
                }
        }
    Surface(
        shape = ErrorCard,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.error,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(top = MaterialTheme.padding.medium)
            .testTag(TestTags.SCAN_REVIEW_PHOTO_PREFIX + photo.number),
    ) {
        Column(modifier = Modifier.padding(top = MaterialTheme.padding.medium, start = MaterialTheme.padding.medium)) {
            Text(text = text, style = MaterialTheme.typography.bodyMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall)) {
                FailedAction(R.string.review_photo_retry, TestTags.SCAN_REVIEW_PHOTO_RETRY_PREFIX + photo.number) {
                    actions.onRetry(photo.key)
                }
                FailedAction(R.string.review_photo_retake, TestTags.SCAN_REVIEW_PHOTO_RETAKE_PREFIX + photo.number) {
                    actions.onRetake(photo.key)
                }
                FailedAction(R.string.review_photo_skip, TestTags.SCAN_REVIEW_PHOTO_SKIP_PREFIX + photo.number) {
                    actions.onRemove(photo.key)
                }
            }
        }
    }
}

@Composable
private fun FailedAction(label: Int, tag: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = MaterialTheme.padding.small),
        modifier = Modifier.testTag(tag),
    ) {
        Text(text = stringResource(label), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun ReadingCard(photo: ReviewPhotoUi) {
    Surface(
        shape = WholeCard,
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(top = MaterialTheme.padding.medium)
            .testTag(TestTags.SCAN_REVIEW_PHOTO_PREFIX + photo.number),
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            ScanThumbnail(photo.thumbnail, photo.number, ThumbnailSizes.Medium)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.review_photo_reading, photo.number),
                    style = MaterialTheme.typography.bodyLarge,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(top = MaterialTheme.padding.small))
            }
        }
    }
}

@Composable
internal fun ReviewTabs(
    state: ReviewState,
    actions: ReviewActions,
    scrollRequest: Int?,
    onScrolled: () -> Unit,
    modifier: Modifier,
    initialPage: Int = 0,
) {
    val pager = rememberPagerState(initialPage = initialPage) { state.photos.size }
    val scope = rememberCoroutineScope()
    LaunchedEffect(scrollRequest) {
        val rowId = scrollRequest?.let { state.rows.getOrNull(it)?.id } ?: return@LaunchedEffect
        val page = state.photos.indexOfFirst { photo -> photo.section?.rows?.any { it.id == rowId } == true }
        if (page >= 0) pager.animateScrollToPage(page)
        onScrolled()
    }
    Column(modifier = modifier.fillMaxSize()) {
        TabStrip(state, pager, actions) { page -> scope.launch { pager.animateScrollToPage(page) } }
        HorizontalPager(state = pager, modifier = Modifier.weight(1f).testTag(TestTags.SCAN_REVIEW_PAGER)) { page ->
            val photo = state.photos.getOrNull(page) ?: return@HorizontalPager
            TabPage(photo, actions)
        }
    }
}

@Composable
private fun TabPage(photo: ReviewPhotoUi, actions: ReviewActions) {
    val section = photo.section
    when {
        photo.phase == PhotoPhase.Reading -> Column(modifier = Modifier.fillMaxSize()) { ReadingCard(photo) }

        section == null -> Column(modifier = Modifier.fillMaxSize()) {
            FailedCard(photo, actions.photo, tab = true)
            TabsHint()
        }

        else ->
            ReviewList(
                section,
                actions.forPhoto(photo.key),
                rememberLazyListState(),
                notUsedOpen = false,
                modifier = Modifier.fillMaxSize(),
                footer = { TabsHint() },
            )
    }
}

@Composable
private fun TabsHint() {
    Text(
        text = stringResource(R.string.review_tabs_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun TabStrip(state: ReviewState, pager: PagerState, actions: ReviewActions, onPick: (Int) -> Unit) {
    val strip = rememberLazyListState()
    LaunchedEffect(pager.currentPage) { strip.scrollToItem(pager.currentPage) }
    LazyRow(
        state = strip,
        contentPadding = PaddingValues(
            horizontal = MaterialTheme.padding.medium,
            vertical = MaterialTheme.padding.small,
        ),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        itemsIndexed(state.photos, key = { _, photo -> photo.key }) { index, photo ->
            val selected = pager.currentPage == index
            val failed = photo.phase == PhotoPhase.Failed
            val border = if (selected) Color.Transparent else MaterialTheme.colorScheme.outlineVariant
            val background = if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent
            Row(
                modifier =
                Modifier
                    .heightIn(min = TabMinHeight)
                    .background(background, TabShape)
                    .border(TabBorder, border, TabShape)
                    .clickable { onPick(index) }
                    .padding(start = MaterialTheme.padding.small)
                    .testTag(TestTags.SCAN_REVIEW_TAB_PREFIX + photo.number),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                ScanThumbnail(photo.thumbnail, photo.number, ThumbnailSizes.Small)
                Text(
                    text = tabLabel(photo),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
                if (selected) {
                    PhotoMenu(photo, actions.photo, withDate = true)
                } else {
                    Box(modifier = Modifier.size(MaterialTheme.padding.small))
                }
            }
        }
    }
}

@Composable
private fun tabLabel(photo: ReviewPhotoUi): String {
    val section = photo.section
    return when {
        photo.phase == PhotoPhase.Failed -> stringResource(R.string.review_tab_failed_label, photo.number)
        section == null -> stringResource(R.string.review_photo_title_alone, photo.number)
        else -> stringResource(R.string.review_tab, photo.number, section.savedCount)
    }
}
