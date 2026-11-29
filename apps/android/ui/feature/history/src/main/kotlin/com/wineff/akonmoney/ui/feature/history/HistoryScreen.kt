package com.wineff.akonmoney.ui.feature.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.navigation.LocalBottomBarHidden
import com.wineff.akonmoney.ui.core.navigation.LocalExpenseUndo
import com.wineff.akonmoney.ui.core.navigation.LocalHistorySeed
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen() {
    val viewModel = routeViewModel<HistoryViewModel>(Route.History)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = LocalSnackbarHostState.current
    val pagerState = rememberPagerState(initialPage = HistoryPage.Timeline.ordinal) { HistoryPage.entries.size }
    val listState = rememberLazyListState()
    var startPageApplied by rememberSaveable { mutableStateOf(false) }
    var shownFilter by rememberSaveable { mutableStateOf(state.filter) }

    LaunchedEffect(state.loading) {
        if (!state.loading && !startPageApplied) {
            pagerState.scrollToPage(state.startPage.ordinal)
            startPageApplied = true
        }
    }
    LaunchedEffect(pagerState, startPageApplied) {
        if (startPageApplied) {
            snapshotFlow { pagerState.settledPage }.collect { viewModel.onPageShown(HistoryPage.entries[it]) }
        }
    }
    LaunchedEffect(state.filter, state.loading) {
        if (!state.loading && state.filter != shownFilter) {
            shownFilter = state.filter
            listState.scrollToItem(0)
        }
    }
    val pendingSeed = LocalHistorySeed.current
    LaunchedEffect(pendingSeed.value, startPageApplied) {
        val seed = pendingSeed.value ?: return@LaunchedEffect
        if (!startPageApplied) return@LaunchedEffect
        viewModel.applySeed(seed)
        pendingSeed.value = null
        pagerState.scrollToPage(HistoryPage.Timeline.ordinal)
    }
    SelectionEffects(state.selection != null, viewModel::clearSelection)
    BackHandler(
        enabled = state.selection == null && state.filter.drillSteps.isNotEmpty(),
        onBack = viewModel::drillBack,
    )
    BackHandler(
        enabled = state.selection == null && state.months.any {
            it.range != null
        },
        onBack = viewModel::clearRange,
    )
    HistoryEventEffect(viewModel, pagerState, listState, snackbarHostState)

    val actions = rememberHistoryActions(viewModel)
    HistoryContent(
        state = state,
        pagerState = pagerState,
        listState = listState,
        actions = actions,
        snackbarHostState = snackbarHostState,
    )
}

@Composable
private fun SelectionEffects(selecting: Boolean, onClear: () -> Unit) {
    val bottomBarHidden = LocalBottomBarHidden.current
    LaunchedEffect(selecting) { bottomBarHidden.value = selecting }
    DisposableEffect(bottomBarHidden) { onDispose { bottomBarHidden.value = false } }
    BackHandler(enabled = selecting, onBack = onClear)
}

@Composable
private fun HistoryEventEffect(
    viewModel: HistoryViewModel,
    pagerState: PagerState,
    listState: LazyListState,
    snackbarHostState: SnackbarHostState,
) {
    val undo = LocalExpenseUndo.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HistoryEvent.Deleted -> undo.offer(event.expenses)

                HistoryEvent.ShowTimeline ->
                    scope.launch {
                        pagerState.animateScrollToPage(HistoryPage.Timeline.ordinal)
                        listState.scrollToItem(0)
                    }

                is HistoryEvent.Error ->
                    scope.launch {
                        snackbarHostState.showSnackbar(event.message ?: resources.getString(R.string.history_error))
                    }
            }
        }
    }
}

@Composable
private fun rememberHistoryActions(viewModel: HistoryViewModel): HistoryActions {
    val navigator = LocalRouteNavigator.current
    return remember(viewModel, navigator) {
        HistoryActions(
            onAdd = { navigator.navigate(Route.AddExpense()) },
            onOpen = { navigator.navigate(Route.EditExpense(it)) },
            onDelete = viewModel::delete,
            onToggle = viewModel::toggleSelection,
            onLoadMore = viewModel::loadMore,
            onLoadAll = viewModel::loadAll,
            onSearch = viewModel::setSearch,
            onOpenFilter = viewModel::openFilter,
            onDismissDialog = viewModel::dismissDialog,
            onCycleTag = viewModel::cycleTag,
            onPeriod = viewModel::setPeriod,
            onCustomRange = viewModel::setCustomRange,
            onAmount = viewModel::setAmount,
            onSort = viewModel::setSort,
            onReset = viewModel::resetFilters,
            onClearAll = {
                viewModel.resetFilters()
                viewModel.setSearch(null)
            },
            onRemoveFilter = viewModel::remove,
            onShowMonth = viewModel::showMonth,
            onSelectRange = viewModel::selectRange,
            onSelectAll = viewModel::selectAll,
            onClearSelection = viewModel::clearSelection,
            onAddTags = viewModel::openAddTags,
            onRemoveTags = viewModel::openRemoveTags,
            onAskDelete = viewModel::askDelete,
            tagPicker =
            TagPickerActions(
                onToggle = viewModel::pickerToggle,
                onRemove = viewModel::pickerRemove,
                onQuery = viewModel::pickerQuery,
                onCategory = viewModel::pickerCategory,
                onDone = viewModel::confirmTags,
                onDismiss = viewModel::dismissDialog,
            ),
            onConfirmDelete = viewModel::confirmDelete,
            onGroup = viewModel::setGroup,
            onDrill = viewModel::drillInto,
        )
    }
}
