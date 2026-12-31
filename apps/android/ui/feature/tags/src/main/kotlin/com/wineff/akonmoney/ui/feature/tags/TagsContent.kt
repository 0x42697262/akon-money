package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBarTitle
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.ResetSettingDialog
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.SearchToolbar
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.icons.LocalMaterialSymbols
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.text.NumberFormat

private const val META_MAX_LINES = 2
private val RowVerticalPadding = 10.dp
private val HeaderTopPadding = 12.dp
private val ListBottomPadding = 88.dp

@Stable
class TagsActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSearch: (String?) -> Unit = {},
    val onMove: (String, String) -> Unit = { _, _ -> },
    val onDrop: () -> Unit = {},
    val onNew: () -> Unit = {},
    val onEdit: (Long) -> Unit = {},
    val onFormChange: (TagForm) -> Unit = {},
    val onSave: () -> Unit = {},
    val onAskDelete: () -> Unit = {},
    val onCancelDelete: () -> Unit = {},
    val onConfirmDelete: () -> Unit = {},
    val onOpenCategories: () -> Unit = {},
    val onAddCategory: () -> Unit = {},
    val onRenameCategory: (String) -> Unit = {},
    val onCategoryNameChange: (String) -> Unit = {},
    val onSaveCategoryName: () -> Unit = {},
    val onAskDeleteCategory: (String) -> Unit = {},
    val onConfirmDeleteCategory: () -> Unit = {},
    val onBackToCategories: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onConfirmResetIcons: () -> Unit = {},
    val onOpenIconPicker: () -> Unit = {},
    val onIconSearch: (String) -> Unit = {},
    val onIconGroup: (IconGroup?) -> Unit = {},
    val onPickIcon: (String) -> Unit = {},
    val onResetIcon: () -> Unit = {},
    val onCloseIconPicker: () -> Unit = {},
    val onOpenColorPicker: () -> Unit = {},
    val onColorSegment: (ColorSegment) -> Unit = {},
    val onPickColor: (Rgb) -> Unit = {},
    val onSpectrum: (Hsv) -> Unit = {},
    val onHexChange: (String) -> Unit = {},
    val onApplyColor: () -> Unit = {},
    val onCancelColor: () -> Unit = {},
)

@Composable
fun TagsContent(
    state: TagsState,
    actions: TagsActions,
    snackbarHostState: SnackbarHostState,
    listState: LazyListState = rememberLazyListState(),
) {
    Scaffold(
        topBar = { scrollBehavior ->
            SearchToolbar(
                searchQuery = state.search,
                onChangeSearchQuery = actions.onSearch,
                titleContent = { AppBarTitle(stringResource(R.string.tags_title)) },
                navigateUp = actions.onBack,
                placeholderText = stringResource(R.string.tags_search_hint),
                actions = {
                    IconButton(
                        onClick = actions.onOpenCategories,
                        modifier = Modifier.testTag(TestTags.TAGS_MANAGE_CATEGORIES),
                    ) {
                        Icon(
                            imageVector = AkonIcons.CreateNewFolder,
                            contentDescription = stringResource(R.string.tags_manage_categories),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHostState = snackbarHostState,
        floatingActionButton = {
            ExtendedFloatingActionButton(
                text = { Text(text = stringResource(R.string.tags_new)) },
                icon = { Icon(AkonIcons.Add, contentDescription = null) },
                onClick = actions.onNew,
                modifier = Modifier.testTag(TestTags.TAGS_NEW),
            )
        },
        keyboardAware = state.search != null,
    ) { padding ->
        when {
            state.load == LoadState.Loading -> Unit
            state.load == LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))
            state.sections.isEmpty() -> TagsEmpty(searching = !state.search.isNullOrBlank(), padding = padding)
            else -> TagList(state, actions, listState, padding)
        }
    }
    TagsDialogs(state, actions)
}

@Composable
private fun TagsEmpty(searching: Boolean, padding: PaddingValues) {
    EmptyScreen(
        title = stringResource(if (searching) R.string.tags_no_match_title else R.string.tags_empty_title),
        modifier = Modifier.padding(padding),
        message = stringResource(if (searching) R.string.tags_no_match_message else R.string.tags_empty_message),
        icon = AkonIcons.Label,
    )
}

@Composable
private fun TagList(state: TagsState, actions: TagsActions, listState: LazyListState, padding: PaddingValues) {
    var sections by remember(state.sections) { mutableStateOf(state.sections) }
    val entries = remember(sections) { sections.entries() }
    val reorderState =
        rememberReorderableLazyListState(listState) { from, to ->
            val fromKey = from.key as? String ?: return@rememberReorderableLazyListState
            val toKey = to.key as? String ?: return@rememberReorderableLazyListState
            val moved = sections.moving(fromKey, toKey) ?: return@rememberReorderableLazyListState
            sections = moved
            actions.onMove(fromKey, toKey)
        }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TestTags.TAGS_LIST),
        state = listState,
        contentPadding = PaddingValues(
            top = padding.calculateTopPadding(),
            bottom = padding.calculateBottomPadding() + ListBottomPadding,
        ),
    ) {
        items(entries, key = { it.key }) { entry ->
            ReorderableItem(reorderState, key = entry.key, enabled = state.canReorder) { dragging ->
                Surface(
                    color =
                    if (dragging) {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    } else {
                        MaterialTheme.colorScheme.background
                    },
                    shadowElevation = if (dragging) MaterialTheme.padding.extraSmall else 0.dp,
                ) {
                    when (entry) {
                        is TagsEntry.Header -> CategoryHeader(entry.section, state.canReorder, actions)
                        is TagsEntry.Row -> TagRowView(entry.row, state.canReorder, actions)
                    }
                }
            }
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.CategoryHeader(
    section: TagSection,
    canReorder: Boolean,
    actions: TagsActions,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(TestTags.TAGS_HEADER_PREFIX + section.category)
            .padding(start = MaterialTheme.padding.medium, top = HeaderTopPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val transfers = stringResource(R.string.tags_transfers_word)
        Text(
            text =
            if (section.allTransfers && !section.category.trim().equals(transfers, ignoreCase = true)) {
                stringResource(R.string.tags_category_transfers, section.category, transfers)
            } else {
                section.category
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        if (canReorder) {
            DragHandle(
                modifier =
                Modifier
                    .testTag(TestTags.TAGS_CATEGORY_DRAG_PREFIX + section.category)
                    .draggableHandle(onDragStopped = actions.onDrop),
            )
        }
    }
}

@Composable
private fun ReorderableCollectionItemScope.TagRowView(row: TagRow, canReorder: Boolean, actions: TagsActions) {
    val tag = row.tag
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { actions.onEdit(tag.id) }
            .testTag(TestTags.TAGS_ROW_PREFIX + tag.id)
            .padding(start = MaterialTheme.padding.medium, top = RowVerticalPadding, bottom = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TagAvatar(color = tag.color(), icon = tag.glyph())
        Spacer(modifier = Modifier.width(MaterialTheme.padding.medium))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = tag.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = rowMeta(row),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = META_MAX_LINES,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (canReorder) {
            DragHandle(
                modifier =
                Modifier
                    .testTag(TestTags.TAGS_DRAG_PREFIX + tag.id)
                    .draggableHandle(onDragStopped = actions.onDrop),
            )
        } else {
            Spacer(modifier = Modifier.width(MaterialTheme.padding.medium))
        }
    }
}

@Composable
private fun DragHandle(modifier: Modifier) {
    Icon(
        imageVector = AkonIcons.DragHandle,
        contentDescription = stringResource(R.string.tags_reorder),
        modifier = modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        tint = MaterialTheme.colorScheme.outline,
    )
}

@Composable
private fun rowMeta(row: TagRow): String {
    val uses = NumberFormat.getIntegerInstance(currentLocale()).format(row.uses)
    val meta = pluralStringResource(R.plurals.tags_row_meta, row.uses.toPluralCount(), row.tag.id, uses)
    return if (row.tag.isTransfer) stringResource(R.string.tags_row_transfer, meta) else meta
}

private fun Long.toPluralCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun TagsDialogs(state: TagsState, actions: TagsActions) {
    val dialog = state.dialog
    val form =
        when (dialog) {
            is TagsDialog.Editor -> dialog.form
            is TagsDialog.ConfirmDeleteTag -> dialog.form
            else -> null
        }
    if (form != null) TagEditorSheet(form, state.categories, state.recentColors, actions)
    if (dialog is TagsDialog.IconPicker) IconPickerSheet(dialog, LocalMaterialSymbols.current, actions)
    if (dialog is TagsDialog.ColorPicker) ColorPickerSheet(dialog, actions)
    if (dialog is TagsDialog.ConfirmDeleteTag) DeleteTagDialog(dialog.form, actions)
    val managing =
        dialog is TagsDialog.Categories ||
            dialog is TagsDialog.CategoryName ||
            dialog is TagsDialog.ConfirmDeleteCategory
    if (managing) CategoryManagerSheet(state.categories, actions)
    if (dialog is TagsDialog.CategoryName) CategoryNameDialog(dialog, actions)
    if (dialog is TagsDialog.ConfirmDeleteCategory) DeleteCategoryDialog(dialog, actions)
    if (dialog is TagsDialog.ConfirmResetIcons) {
        ResetSettingDialog(
            title = stringResource(R.string.tags_icons_reset_title),
            text = stringResource(R.string.tags_icons_reset_text),
            onConfirm = actions.onConfirmResetIcons,
            onDismiss = actions.onDismiss,
        )
    }
}
