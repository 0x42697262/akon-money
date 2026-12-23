package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.insights.compare.CompareActions
import com.wineff.akonmoney.ui.feature.insights.compare.CompareContent
import com.wineff.akonmoney.ui.feature.insights.compare.CompareViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationActions
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationContent
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationViewModel
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionViewModel
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualViewModel
import com.wineff.akonmoney.ui.core.R as CoreR

fun routeOf(report: ReportKind): Route? = when (report) {
    ReportKind.LifestyleInflation -> Route.LifestyleInflation
    ReportKind.Projection -> Route.Projection
    ReportKind.CompareTags -> Route.CompareTags
    ReportKind.Unusual -> Route.UnusualSpending
    else -> null
}

fun routeOf(target: InsightTarget): Route = when (target) {
    is InsightTarget.Drill -> Route.InsightDetail(target.drill)
    is InsightTarget.History -> Route.HistoryFiltered(target.seed)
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
                onConfirmReset = viewModel::confirmResetFilters,
                onGroupBy = viewModel::setGroupBy,
                onOpen = { navigator.navigate(routeOf(it)) },
                onSelectMonths = viewModel::selectMonths,
                onSelectWeekdays = viewModel::selectWeekdays,
                onSelectDay = viewModel::selectDay,
                onOpenReport = { report -> routeOf(report)?.let(navigator::navigate) },
                onRetry = viewModel::retry,
            )
        }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is InsightsEvent.SaveFailed ->
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(CoreR.string.error_save)) }

                is InsightsEvent.FiltersUnreadable ->
                    scope.launch {
                        val result =
                            snackbarHostState.showSnackbar(
                                message = resources.getString(R.string.insights_filters_unreadable),
                                actionLabel = resources.getString(CoreR.string.action_reset),
                                duration = SnackbarDuration.Long,
                            )
                        if (result == SnackbarResult.ActionPerformed) viewModel.askResetFilters(event.groupBy)
                    }

                InsightsEvent.FiltersReset ->
                    scope.launch {
                        snackbarHostState.showSnackbar(resources.getString(R.string.insights_filters_reset_done))
                    }
            }
        }
    }
    InsightsContent(state, actions, snackbarHostState)
}

@Composable
fun LifestyleInflationScreen() {
    val viewModel = routeViewModel<InflationViewModel>(Route.LifestyleInflation)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            InflationActions(
                onBack = navigator::back,
                onSelectMonths = viewModel::selectMonths,
                onAddStep = viewModel::openAddStep,
                onEditStep = viewModel::openEditStep,
                onStepMonth = viewModel::setStepMonth,
                onStepAmount = viewModel::setStepAmount,
                onSaveStep = viewModel::saveStep,
                onDeleteStep = viewModel::deleteStep,
                onDismissSheet = viewModel::dismissSheet,
                onOpenMigration = viewModel::openMigration,
                onMigrationBefore = viewModel::setMigrationBefore,
                onMigrationNow = viewModel::setMigrationNow,
                onAcceptMigration = viewModel::acceptMigration,
                onDismissMigration = viewModel::dismissMigration,
                onRetry = viewModel::retry,
            )
        }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(CoreR.string.error_save)) }
        }
    }
    InflationContent(state, actions, snackbarHostState)
}

@Composable
fun ProjectionScreen() {
    val viewModel = routeViewModel<ProjectionViewModel>(Route.Projection)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            ProjectionActions(
                onBack = navigator::back,
                onTab = viewModel::selectTab,
                onMethod = viewModel::setMethod,
                onRecord = viewModel::recordCurrent,
            )
        }
    ProjectionContent(state, actions)
}

@Composable
fun CompareTagsScreen() {
    val viewModel = routeViewModel<CompareViewModel>(Route.CompareTags)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            CompareActions(
                onBack = navigator::back,
                onAddTags = viewModel::openPicker,
                onRemoveTag = viewModel::removeTag,
                onRange = viewModel::setRange,
                onCustomRange = viewModel::setCustomRange,
                onDismiss = viewModel::dismissDialog,
                picker =
                TagPickerActions(
                    onToggle = viewModel::pickerToggle,
                    onRemove = viewModel::pickerRemove,
                    onQuery = viewModel::pickerQuery,
                    onCategory = viewModel::pickerCategory,
                    onDone = viewModel::confirmPicker,
                    onDismiss = viewModel::dismissDialog,
                ),
            )
        }
    CompareContent(state, actions)
}

@Composable
fun UnusualSpendingScreen() {
    val viewModel = routeViewModel<UnusualViewModel>(Route.UnusualSpending)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            UnusualActions(
                onBack = navigator::back,
                onTab = viewModel::selectTab,
                onRange = viewModel::setRange,
                onCustomRange = viewModel::setCustomRange,
                onDismiss = viewModel::dismissDialog,
                onOpenDay = { seed -> navigator.navigate(routeOf(InsightTarget.History(seed))) },
            )
        }
    UnusualContent(state, actions)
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
    onSelectMonths = viewModel::selectMonths,
    onRetry = viewModel::retry,
)
