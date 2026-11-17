package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.Scroller
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.components.VerticalFastScroller
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.icon
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.util.currentLocale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.time.YearMonth
import java.time.format.DateTimeFormatter

private const val TAG_SEPARATOR = ", "
private const val ROW_CONTENT_TYPE = "row"
private const val DAY_CONTENT_TYPE = "day"

@Composable
internal fun TimelinePage(
    state: HistoryState,
    listState: LazyListState,
    actions: HistoryActions,
    contentPadding: PaddingValues,
) {
    if (state.entries.isEmpty()) {
        HistoryEmpty(state, actions)
        return
    }
    LoadMoreEffect(listState, state.entries.size, state.canLoadMore, actions.onLoadMore)
    val resources = LocalResources.current
    val locale = currentLocale()
    val entries by rememberUpdatedState(state.entries)
    val monthTotals by rememberUpdatedState(state.monthTotals)
    val grouped = state.filter.isGrouped
    val monthFormatter = DateTimeFormatter.ofPattern(HistoryConstants.MONTH_PATTERN, locale)
    VerticalFastScroller(
        listState = listState,
        bottomContentPadding = contentPadding.calculateBottomPadding(),
        thumbLabel = {
            entries.getOrNull(listState.firstVisibleItemIndex)?.takeIf { grouped }?.let { entry ->
                val month = YearMonth.from(entry.date)
                monthTotals[month]?.let { total ->
                    resources.getString(R.string.history_bubble, month.format(monthFormatter), total)
                }
            }
        },
    ) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag(TestTags.HISTORY_LIST),
            contentPadding = contentPadding,
        ) {
            state.entries.forEach { entry ->
                when (entry) {
                    is TimelineEntry.Day ->
                        stickyHeader(
                            key = Scroller.STICKY_HEADER_KEY_PREFIX + entry.key,
                            contentType = DAY_CONTENT_TYPE,
                        ) {
                            DayHeader(
                                label = dayLabelText(entry.label),
                                total = entry.total,
                                modifier = Modifier.background(MaterialTheme.colorScheme.background),
                            )
                        }

                    is TimelineEntry.Row ->
                        item(key = entry.key, contentType = ROW_CONTENT_TYPE) {
                            HistoryRow(entry.item, state, actions)
                        }
                }
            }
        }
    }
}

@Composable
private fun LoadMoreEffect(listState: LazyListState, count: Int, canLoadMore: Boolean, onLoadMore: () -> Unit) {
    val loadMore by rememberUpdatedState(onLoadMore)
    LaunchedEffect(listState, count, canLoadMore) {
        if (!canLoadMore) return@LaunchedEffect
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .filter { it >= count - HistoryConstants.LOAD_AHEAD }
            .collect { loadMore() }
    }
}

@Composable
private fun HistoryRow(item: HistoryItem, state: HistoryState, actions: HistoryActions) {
    val selection = state.selection
    val selected = selection != null && item.id in selection.ids
    val row: @Composable () -> Unit = {
        val tag = item.tags.firstOrNull()
        ExpenseRow(
            title = item.note.ifBlank { tag?.name ?: stringResource(R.string.history_no_note) },
            subtitle = rowSubtitle(item, state),
            amount = item.amount,
            avatarColor = tag?.color() ?: FallbackTagColor,
            icon = tag?.icon() ?: AkonIcons.Label,
            muted = item.isTransfer,
            selected = selected,
            onClick = { if (selection != null) actions.onToggle(item) else actions.onOpen(item.id) },
            onLongClick = { actions.onToggle(item) },
            leading = if (selection != null) {
                { Checkbox(checked = selected, onCheckedChange = null) }
            } else {
                null
            },
        )
    }
    val modifier = Modifier.fillMaxWidth().testTag(TestTags.EXPENSE_ROW_PREFIX + item.id)
    if (selection != null) {
        Box(modifier = modifier) { row() }
    } else {
        SwipeToDeleteBox(onDelete = { actions.onDelete(item.id) }, modifier = modifier) { row() }
    }
}

@Composable
private fun rowSubtitle(item: HistoryItem, state: HistoryState): String {
    val tags = item.tags.joinToString(TAG_SEPARATOR) { it.name }.ifEmpty { stringResource(R.string.history_untagged) }
    val locale = currentLocale()
    val trailing =
        if (state.filter.isGrouped) {
            item.time?.format(DateTimeFormatter.ofPattern(HistoryConstants.TIME_PATTERN, locale))
        } else {
            dayLabelText(dayLabel(item.date, state.today, locale))
        }
    val base =
        when {
            item.isTransfer -> stringResource(R.string.history_row_transfer, tags)
            trailing != null -> stringResource(R.string.history_row_meta, tags, trailing)
            else -> tags
        }.let { if (item.ratePending) stringResource(R.string.history_row_rate_pending, it) else it }
    return if (state.showTransactionIds) stringResource(R.string.history_row_id, item.id, base) else base
}

@Composable
internal fun HistoryEmpty(state: HistoryState, actions: HistoryActions, modifier: Modifier = Modifier) {
    if (!state.hasExpenses) {
        EmptyScreen(
            title = stringResource(R.string.history_empty_title),
            modifier = modifier,
            message = stringResource(R.string.history_empty_message),
            icon = AkonIcons.History,
        )
    } else {
        EmptyScreen(
            title = stringResource(R.string.history_no_match_title),
            modifier = modifier,
            message = stringResource(R.string.history_no_match_message),
            icon = AkonIcons.Search,
            actions =
            listOf(
                EmptyScreenAction(
                    title = stringResource(R.string.history_clear_filters),
                    icon = AkonIcons.Close,
                    onClick = actions.onClearAll,
                ),
            ),
        )
    }
}
