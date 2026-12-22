package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.AppBarTitle
import com.wineff.akonmoney.ui.core.components.ConfirmDialog
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.PageTabs
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.SearchToolbar
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import com.wineff.akonmoney.ui.core.R as CoreR

private val ChipSpacing = 8.dp
private val ChipIconSize = 18.dp
private val PageTabsBottomPadding = 8.dp
internal val FabClearance = 88.dp

@Stable
class HistoryActions(
    val onAdd: () -> Unit = {},
    val onOpen: (Long) -> Unit = {},
    val onDelete: (Long) -> Unit = {},
    val onToggle: (HistoryItem) -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onLoadAll: () -> Unit = {},
    val onSearch: (String?) -> Unit = {},
    val onOpenFilter: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    val onCycleTag: (Long) -> Unit = {},
    val onPeriod: (Period) -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onAmount: (Long?, Long?) -> Unit = { _, _ -> },
    val onSort: (ExpenseSort) -> Unit = {},
    val onReset: () -> Unit = {},
    val onClearAll: () -> Unit = {},
    val onRemoveFilter: (ActiveFilter) -> Unit = {},
    val onShowMonth: (YearMonth) -> Unit = {},
    val onSelectDays: (YearMonth, BarSelection) -> Unit = { _, _ -> },
    val onSelectAll: () -> Unit = {},
    val onClearSelection: () -> Unit = {},
    val onAddTags: () -> Unit = {},
    val onRemoveTags: () -> Unit = {},
    val onAskDelete: () -> Unit = {},
    val tagPicker: TagPickerActions = TagPickerActions(),
    val onConfirmDelete: () -> Unit = {},
    val onGroup: (HistoryGroup) -> Unit = {},
    val onDrill: (TimelineGroup, LocalDate, LocalDate) -> Unit = { _, _, _ -> },
    val onRetry: () -> Unit = {},
)

@Composable
fun HistoryContent(
    state: HistoryState,
    pagerState: PagerState,
    listState: LazyListState,
    actions: HistoryActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val selection = state.selection
    Scaffold(
        modifier = modifier,
        topBar = { HistoryTopBar(state, actions) },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = { if (selection != null) SelectionBar(actions) },
        floatingActionButton = {
            if (selection == null && state.load == LoadState.Content) {
                FloatingActionButton(onClick = actions.onAdd) {
                    Icon(AkonIcons.Add, contentDescription = stringResource(R.string.history_add))
                }
            }
        },
    ) { padding ->
        when (state.load) {
            LoadState.Loading -> LoadingScreen(Modifier.padding(padding))
            LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))
            LoadState.Content, LoadState.Empty -> HistoryPages(state, pagerState, listState, actions, padding)
        }
    }
    HistoryDialogHost(state, actions)
}

@Composable
private fun HistoryTopBar(state: HistoryState, actions: HistoryActions) {
    val selection = state.selection
    if (selection != null) {
        AppBar(
            title = null,
            actionModeTitle = stringResource(R.string.history_selected, selection.count, selection.total),
            onCancelActionMode = actions.onClearSelection,
            actionModeActions = {
                IconButton(onClick = actions.onSelectAll, modifier = Modifier.testTag(TestTags.HISTORY_SELECT_ALL)) {
                    Icon(AkonIcons.SelectAll, contentDescription = stringResource(R.string.history_select_all))
                }
            },
        )
    } else {
        SearchToolbar(
            searchQuery = state.filter.search,
            onChangeSearchQuery = actions.onSearch,
            modifier = Modifier.testTag(TestTags.HISTORY_SEARCH),
            titleContent = { AppBarTitle(stringResource(R.string.history_title)) },
            placeholderText = stringResource(R.string.history_search_hint),
            actions = {
                IconButton(onClick = actions.onOpenFilter, modifier = Modifier.testTag(TestTags.HISTORY_FILTER)) {
                    Icon(
                        imageVector = AkonIcons.FilterList,
                        contentDescription = stringResource(R.string.history_filter),
                        tint =
                        if (state.filter.hasFilters) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            },
        )
    }
}

@Composable
private fun HistoryPages(
    state: HistoryState,
    pagerState: PagerState,
    listState: LazyListState,
    actions: HistoryActions,
    padding: PaddingValues,
) {
    val scope = rememberCoroutineScope()
    val bottom = PaddingValues(bottom = padding.calculateBottomPadding() + FabClearance)
    Column(modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
        PageTabs(
            titles = listOf(
                stringResource(R.string.history_page_timeline),
                stringResource(R.string.history_page_months),
            ),
            selectedIndex = pagerState.currentPage,
            onSelect = { scope.launch { pagerState.animateScrollToPage(it) } },
            modifier = Modifier.padding(bottom = PageTabsBottomPadding),
        )
        if (state.activeFilters.isNotEmpty()) ActiveFilterChips(state, actions)
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize().testTag(TestTags.HISTORY_PAGER),
            verticalAlignment = Alignment.Top,
            userScrollEnabled = state.selection == null,
            key = { it },
        ) { page ->
            when (HistoryPage.entries[page]) {
                HistoryPage.Timeline -> TimelinePage(state, listState, actions, bottom)
                HistoryPage.Months -> MonthsPage(state, actions, bottom)
            }
        }
    }
}

private const val WEEKDAY_SEPARATOR = ", "

@Composable
private fun ActiveFilterChips(state: HistoryState, actions: HistoryActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
    ) {
        state.activeFilters.forEach { active ->
            val exclude = active is ActiveFilter.Exclude
            InputChip(
                selected = !exclude,
                onClick = { actions.onRemoveFilter(active) },
                label = { Text(text = activeFilterLabel(active, state.today)) },
                modifier = Modifier.testTag(TestTags.HISTORY_CHIP_PREFIX + active.key),
                leadingIcon = {
                    Icon(
                        imageVector = AkonIcons.Close,
                        contentDescription = stringResource(R.string.history_remove_filter),
                        modifier = Modifier.size(ChipIconSize),
                    )
                },
                colors =
                if (exclude) {
                    InputChipDefaults.inputChipColors(
                        labelColor = MaterialTheme.colorScheme.error,
                        leadingIconColor = MaterialTheme.colorScheme.error,
                    )
                } else {
                    InputChipDefaults.inputChipColors()
                },
                border =
                if (exclude) BorderStroke(1.dp, MaterialTheme.colorScheme.error) else null,
            )
        }
    }
}

@Composable
internal fun activeFilterLabel(active: ActiveFilter, today: LocalDate): String = when (active) {
    is ActiveFilter.Dates -> periodLabel(active.period, active.from, active.to, today)

    is ActiveFilter.Include ->
        active.tags.singleOrNull()?.name
            ?: pluralStringResource(R.plurals.history_chip_tags, active.tags.size, active.tags.size)

    is ActiveFilter.Exclude ->
        active.tags.singleOrNull()?.name
            ?: pluralStringResource(R.plurals.history_chip_hidden_tags, active.tags.size, active.tags.size)

    is ActiveFilter.Amount -> amountLabel(active.low, active.high)

    is ActiveFilter.Weekdays -> weekdaysLabel(active.days)

    is ActiveFilter.Sorted -> sortLabel(active.sort)

    is ActiveFilter.Grouped ->
        stringResource(
            when (active.group) {
                TimelineGroup.Month -> R.string.history_grouped_month
                TimelineGroup.Week -> R.string.history_grouped_week
                else -> R.string.history_grouped_day
            },
        )
}

@Composable
private fun weekdaysLabel(days: List<DayOfWeek>): String {
    val locale = currentLocale()
    return days.joinToString(WEEKDAY_SEPARATOR) { it.getDisplayName(TextStyle.SHORT, locale) }
}

@Composable
internal fun amountLabel(low: String, high: String?): String = if (high == null) {
    stringResource(R.string.history_amount_from, low)
} else {
    stringResource(R.string.history_amount_range, low, high)
}

@Composable
internal fun periodLabel(period: Period, from: LocalDate?, to: LocalDate?, today: LocalDate): String = when (period) {
    Period.All -> stringResource(R.string.history_period_all)

    Period.ThisMonth -> stringResource(R.string.history_period_this_month)

    Period.LastMonth -> stringResource(R.string.history_period_last_month)

    Period.ThreeMonths -> stringResource(R.string.history_period_three_months)

    Period.Month, Period.Week, Period.Day, Period.Custom ->
        rangeLabel(period, from, to, today) ?: stringResource(R.string.history_period_custom)
}

@Composable
private fun rangeLabel(period: Period, from: LocalDate?, to: LocalDate?, today: LocalDate): String? {
    val locale = currentLocale()
    if (from == null) return null
    return when (period) {
        Period.Month -> monthLabel(from, locale)

        Period.Day -> dayLabelText(dayLabel(from, today, locale))

        Period.Week -> to?.let { weekLabel(from, it, today, locale) }

        else -> to?.let {
            val formatter = DateTimeFormatter.ofPattern(HistoryConstants.DAY_PATTERN, locale)
            stringResource(R.string.history_chip_range, from.format(formatter), it.format(formatter))
        }
    }
}

@Composable
internal fun sortLabel(sort: ExpenseSort): String = stringResource(
    when (sort) {
        ExpenseSort.Newest -> R.string.history_sort_newest
        ExpenseSort.Oldest -> R.string.history_sort_oldest
        ExpenseSort.HighestAmount -> R.string.history_sort_highest
        ExpenseSort.LowestAmount -> R.string.history_sort_lowest
    },
)

@Composable
private fun SelectionBar(actions: HistoryActions) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
        Row(
            modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars),
            horizontalArrangement = Arrangement.SpaceEvenly,
        ) {
            SelectionAction(
                AkonIcons.NewLabel,
                stringResource(R.string.history_add_tags),
                TestTags.HISTORY_ADD_TAGS,
                actions.onAddTags,
            )
            SelectionAction(
                AkonIcons.LabelOff,
                stringResource(R.string.history_remove_tags),
                TestTags.HISTORY_REMOVE_TAGS,
                actions.onRemoveTags,
            )
            SelectionAction(
                AkonIcons.Delete,
                stringResource(R.string.history_delete),
                TestTags.HISTORY_DELETE,
                actions.onAskDelete,
                destructive = true,
            )
        }
    }
}

@Composable
private fun SelectionAction(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
) {
    val color = if (destructive) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
    TextButton(onClick = onClick, modifier = Modifier.testTag(tag)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, tint = color)
            Text(text = label, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

@Composable
private fun BulkTagPickerSheet(dialog: HistoryDialog, picker: BulkTagPicker?, actions: HistoryActions) {
    AdaptiveSheet(onDismissRequest = actions.tagPicker.onDismiss) {
        BulkTagPickerContent(dialog, picker, actions)
    }
}

@Composable
internal fun BulkTagPickerContent(dialog: HistoryDialog, picker: BulkTagPicker?, actions: HistoryActions) {
    val removing = dialog == HistoryDialog.RemoveTags
    val groups = picker?.groups.orEmpty()
    TagPickerContent(
        title = stringResource(if (removing) R.string.history_remove_tags else R.string.history_add_tags),
        groups = groups,
        state = picker?.state ?: TagPickerState(emptyList()),
        actions = actions.tagPicker,
        emptyLabel =
        if (removing && groups.isEmpty()) {
            stringResource(R.string.history_pick_none)
        } else {
            stringResource(CoreR.string.tag_picker_empty)
        },
    )
}

@Composable
private fun HistoryDialogHost(state: HistoryState, actions: HistoryActions) {
    when (val dialog = state.dialog) {
        HistoryDialog.Filter -> FilterSheet(state, actions)

        HistoryDialog.AddTags, HistoryDialog.RemoveTags -> BulkTagPickerSheet(dialog, state.tagPicker, actions)

        is HistoryDialog.ConfirmDelete ->
            ConfirmDialog(
                title = pluralStringResource(R.plurals.history_delete_title, dialog.count, dialog.count),
                text = stringResource(R.string.history_delete_text),
                confirmLabel = stringResource(R.string.history_delete),
                onConfirm = actions.onConfirmDelete,
                onDismissRequest = actions.onDismissDialog,
            )

        null -> Unit
    }
}
