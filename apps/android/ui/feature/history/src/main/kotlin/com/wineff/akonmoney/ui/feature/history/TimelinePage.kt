package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.Icon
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
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.PinToTopOnInsert
import com.wineff.akonmoney.ui.core.components.Scroller
import com.wineff.akonmoney.ui.core.components.SwipeToDeleteBox
import com.wineff.akonmoney.ui.core.components.VerticalFastScroller
import com.wineff.akonmoney.ui.core.components.row.ExpenseListRow
import com.wineff.akonmoney.ui.core.components.row.ExpenseRowData
import com.wineff.akonmoney.ui.core.components.row.clockTime
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.format.is24HourClock
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.util.currentLocale
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import java.time.YearMonth

private const val ROW_CONTENT_TYPE = "row"
private const val DAY_CONTENT_TYPE = "day"
private const val SUMMARY_CONTENT_TYPE = "summary"
private const val USUAL_CONTENT_TYPE = "usual"
private const val SUMMARY_CARD_KEY = "summary_card"
private val HeaderIconSize = 16.dp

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
    val grouped = state.group == TimelineGroup.Timeline
    val monthFormatter = DateFormats.formatter(DateSkeleton.ShortMonthYear, locale)
    PinToTopOnInsert(listState, state.entries.firstOrNull()?.let(::entryListKey))
    VerticalFastScroller(
        listState = listState,
        bottomContentPadding = contentPadding.calculateBottomPadding(),
        onThumbDragStarted = actions.onLoadAll,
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
            state.summary?.let { summary ->
                item(key = SUMMARY_CARD_KEY, contentType = SUMMARY_CARD_KEY) { SummaryCard(summary) }
            }
            state.entries.forEach { entry ->
                when (entry) {
                    is TimelineEntry.Summary ->
                        item(key = entryListKey(entry), contentType = SUMMARY_CONTENT_TYPE) {
                            SummaryRowItem(entry.row, actions.onDrill)
                        }

                    is TimelineEntry.Day -> dayItems(entry, state, actions)

                    is TimelineEntry.Row ->
                        item(key = entryListKey(entry), contentType = ROW_CONTENT_TYPE) {
                            HistoryRow(entry.item, state, actions)
                        }
                }
            }
        }
    }
}

private fun LazyListScope.dayItems(entry: TimelineEntry.Day, state: HistoryState, actions: HistoryActions) {
    stickyHeader(key = entryListKey(entry), contentType = DAY_CONTENT_TYPE) {
        GroupHeader(entry, state.headerTapFilter, actions)
    }
    if (entry.kind != TimelineGroup.Timeline || entry.date != state.usuallyNextDay) return
    state.usuallyNext.forEach { row ->
        item(key = HistoryConstants.USUAL_KEY_PREFIX + row.member, contentType = USUAL_CONTENT_TYPE) {
            UsuallyNextRow(row, actions, Modifier.animateItem())
        }
    }
}

private fun entryListKey(entry: TimelineEntry): Any = when (entry) {
    is TimelineEntry.Day -> Scroller.STICKY_HEADER_KEY_PREFIX + entry.key
    is TimelineEntry.Row, is TimelineEntry.Summary -> entry.key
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
        ExpenseListRow(
            data = item.toRow(rowTime(item, state)),
            showId = state.showTransactionIds,
            selected = selected,
            selecting = selection != null,
            onClick = { if (selection != null) actions.onToggle(item) else actions.onOpen(item.id) },
            onLongClick = { actions.onToggle(item) },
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
private fun GroupHeader(entry: TimelineEntry.Day, tapFilter: Boolean, actions: HistoryActions) {
    val tappable = tapFilter && entry.kind == TimelineGroup.Timeline
    val label = dayLabelText(entry.label)
    val description = stringResource(R.string.history_header_filter, label)
    DayHeader(
        label = label,
        total = entry.total,
        modifier =
        Modifier
            .background(MaterialTheme.colorScheme.background)
            .then(
                if (tappable) {
                    Modifier
                        .clickable(onClickLabel = description) { actions.onDrill(entry.kind, entry.date, entry.to) }
                        .testTag(TestTags.HISTORY_HEADER_PREFIX + entry.kind.name.lowercase() + "_" + entry.date)
                } else {
                    Modifier
                },
            ),
        trailing =
        if (tappable) {
            {
                Icon(
                    imageVector = AkonIcons.FilterAlt,
                    contentDescription = null,
                    modifier = Modifier.size(HeaderIconSize),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
    )
}

@Composable
private fun rowTime(item: HistoryItem, state: HistoryState): String? {
    val locale = currentLocale()
    return if (state.filter.isGrouped) {
        item.time?.let { clockTime(it, locale, is24HourClock()) }
    } else {
        dayLabelText(dayLabel(item.date, state.today, locale))
    }
}

internal fun HistoryItem.toRow(time: String?): ExpenseRowData = ExpenseRowData(
    id = id,
    note = note,
    tags = tags,
    amount = amount,
    time = time,
    isTransfer = isTransfer,
    ratePending = ratePending,
)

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
