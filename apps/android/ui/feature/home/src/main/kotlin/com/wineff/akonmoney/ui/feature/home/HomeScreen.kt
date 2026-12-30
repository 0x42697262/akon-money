package com.wineff.akonmoney.ui.feature.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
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
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.core.R as CoreR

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

    LaunchedEffect(state.load) {
        if (state.load == LoadState.Content && !startPageApplied) {
            pagerState.scrollToPage(state.startPage.ordinal)
            startPageApplied = true
        }
    }
    LaunchedEffect(pagerState, startPageApplied) {
        if (startPageApplied) {
            snapshotFlow { pagerState.settledPage }.collect { viewModel.onPageShown(HomePage.entries[it]) }
        }
    }
    HomeEventEffect(viewModel, snackbarHostState)

    val actions =
        remember(viewModel, navigator) {
            HomeActions(
                onAdd = { navigator.navigate(Route.AddExpense()) },
                onOpenAdd = { navigator.navigate(Route.AddChooser) },
                onAddOn = { navigator.navigate(Route.AddExpense(ExpenseSeed(date = it))) },
                onGroupBy = viewModel::setGroupBy,
                onSelectDay = viewModel::selectDay,
                onPreviousMonth = viewModel::previousMonth,
                onNextMonth = viewModel::nextMonth,
                onOpenInsights = { navigator.navigate(Route.Insights) },
                onSearch = { navigator.navigate(Route.History) },
                onRestore = { picker.launch(arrayOf(ANY_DOCUMENT)) },
                onConfirmRestore = viewModel::confirmRestore,
                onDismissDialog = viewModel::dismissDialog,
                onRetry = viewModel::retry,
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
                HomeEvent.Restored ->
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.home_restored)) }

                is HomeEvent.Error ->
                    scope.launch {
                        snackbarHostState.showSnackbar(errorMessage(resources, event.code))
                    }

                is HomeEvent.SaveFailed ->
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(CoreR.string.error_save)) }
            }
        }
    }
}
