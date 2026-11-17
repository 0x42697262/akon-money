package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel

fun routeOf(target: InsightTarget): Route = when (target) {
    is InsightTarget.Drill -> Route.InsightDetail(target.drill)
    is InsightTarget.History -> Route.HistoryFiltered(target.seed)
    is InsightTarget.Expense -> Route.EditExpense(target.id)
}

@Composable
fun InsightsScreen() {
    val viewModel = routeViewModel<InsightsViewModel>(Route.Insights)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            InsightsActions(
                onTab = viewModel::selectTab,
                onRange = viewModel::setRange,
                onOpenDates = viewModel::openCustomRange,
                onCustomRange = viewModel::setCustomRange,
                onDismiss = viewModel::dismissDialog,
                onGroupBy = viewModel::setGroupBy,
                onOpen = { navigator.navigate(routeOf(it)) },
                onSelectMonth = viewModel::selectMonth,
                onSelectWeekday = viewModel::selectWeekday,
                onSelectDay = viewModel::selectDay,
            )
        }
    InsightsContent(state, actions, LocalSnackbarHostState.current)
}

@Composable
fun InsightDetailScreen(route: Route.InsightDetail) {
    val viewModel = routeViewModel<DrillViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions = remember(viewModel, navigator, state.history) { drillActions(viewModel, navigator, state) }
    DrillContent(state, actions)
}

private fun drillActions(viewModel: DrillViewModel, navigator: RouteNavigator, state: DrillState) = DrillActions(
    onBack = navigator::back,
    onHistory = { state.history?.let { navigator.navigate(Route.HistoryFiltered(it)) } },
    onTag = viewModel::selectTag,
    onSelectMonth = viewModel::selectMonth,
    onExpense = { navigator.navigate(Route.EditExpense(it)) },
)
