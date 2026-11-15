package com.wineff.akonmoney.ui.feature.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch

private const val ANY_DOCUMENT = "*/*"

@Composable
fun HomeScreen() {
    val viewModel = routeViewModel<HomeViewModel>(Route.Home)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val pagerState = rememberPagerState(initialPage = HomePage.Pace.ordinal) { HomePage.entries.size }
    var startPageApplied by rememberSaveable { mutableStateOf(false) }
    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            uri?.let { viewModel.onBackupPicked(it.toString()) }
        }

    LaunchedEffect(state.loading) {
        if (!state.loading && !startPageApplied) {
            pagerState.scrollToPage(state.startPage.ordinal)
            startPageApplied = true
        }
    }
    HomeEventEffect(viewModel, snackbarHostState)

    val actions =
        remember(viewModel, navigator) {
            HomeActions(
                onAdd = { navigator.navigate(Route.AddExpense()) },
                onAddOn = { navigator.navigate(Route.AddExpense(ExpenseSeed(date = it))) },
                onOpenExpense = { navigator.navigate(Route.EditExpense(it)) },
                onDelete = viewModel::delete,
                onGroupBy = viewModel::setGroupBy,
                onSelectDay = viewModel::selectDay,
                onPreviousMonth = viewModel::previousMonth,
                onNextMonth = viewModel::nextMonth,
                onOpenInsights = { navigator.navigate(Route.Insights) },
                onSearch = { navigator.navigate(Route.History) },
                onRestore = { picker.launch(arrayOf(ANY_DOCUMENT)) },
                onConfirmRestore = viewModel::confirmRestore,
                onDismissDialog = viewModel::dismissDialog,
            )
        }
    HomeContent(state = state, pagerState = pagerState, actions = actions, snackbarHostState = snackbarHostState)
}

@Composable
private fun HomeEventEffect(viewModel: HomeViewModel, snackbarHostState: SnackbarHostState) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is HomeEvent.Deleted ->
                    scope.launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message = resources.getString(R.string.home_deleted),
                                actionLabel = resources.getString(R.string.home_undo),
                                duration = SnackbarDuration.Long,
                            )
                        if (result == SnackbarResult.ActionPerformed) viewModel.undoDelete(event.expense)
                    }

                HomeEvent.Restored ->
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.home_restored)) }

                is HomeEvent.Error ->
                    scope.launch {
                        snackbarHostState.showSnackbar(event.message ?: resources.getString(R.string.home_error))
                    }
            }
        }
    }
}
