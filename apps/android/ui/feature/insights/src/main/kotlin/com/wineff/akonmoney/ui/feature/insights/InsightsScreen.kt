package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionViewModel
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualViewModel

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
                onGroupBy = viewModel::setGroupBy,
                onOpen = { navigator.navigate(routeOf(it)) },
                onSelectMonths = viewModel::selectMonths,
                onSelectWeekdays = viewModel::selectWeekdays,
                onSelectDay = viewModel::selectDay,
                onOpenReport = { report -> routeOf(report)?.let(navigator::navigate) },
            )
        }
    InsightsContent(state, actions, LocalSnackbarHostState.current)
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
            )
        }
    InflationContent(state, actions)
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
)
