package com.wineff.akonmoney.ui.feature.insights

import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.insights.compare.CompareActions
import com.wineff.akonmoney.ui.feature.insights.compare.CompareContent
import com.wineff.akonmoney.ui.feature.insights.compare.CompareEvent
import com.wineff.akonmoney.ui.feature.insights.compare.CompareViewModel
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillViewModel
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseActions
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseContent
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseEvent
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseViewModel
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationActions
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationContent
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationViewModel
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumActions
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumContent
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumEvent
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumViewModel
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionActions
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionContent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionEvent
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionViewModel
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenarioUndo
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosActions
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosContent
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosEvent
import com.wineff.akonmoney.ui.feature.insights.scenarios.ScenariosViewModel
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualActions
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualContent
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.core.R as CoreR

fun routeOf(report: ReportKind): Route? = when (report) {
    ReportKind.LifestyleInflation -> Route.LifestyleInflation
    ReportKind.Projection -> Route.Projection
    ReportKind.CompareTags -> Route.CompareTags
    ReportKind.Unusual -> Route.UnusualSpending
    ReportKind.Momentum -> Route.Momentum()
    ReportKind.Impulse -> Route.Impulse()
    ReportKind.Scenarios -> Route.Scenarios()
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
                onRetryReport = viewModel::retryReport,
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
                onRetry = viewModel::retry,
            )
        }
    val snackbarHostState = LocalSnackbarHostState.current
    ErrorCodeEffect(viewModel, viewModel.events, snackbarHostState) { event ->
        when (event) {
            is ProjectionEvent.SaveFailed -> event.code
        }
    }
    ProjectionContent(state, actions, snackbarHostState)
}

@Composable
private fun <T> ErrorCodeEffect(
    key: Any,
    events: Flow<T>,
    snackbarHostState: SnackbarHostState,
    codeOf: (T) -> ErrorCode,
) {
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(key) {
        events.collect { event ->
            scope.launch { snackbarHostState.showSnackbar(errorMessage(resources, codeOf(event))) }
        }
    }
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
                onTrendPoint = viewModel::selectTrendPoint,
                onRetry = viewModel::retry,
            )
        }
    val snackbarHostState = LocalSnackbarHostState.current
    ErrorCodeEffect(viewModel, viewModel.events, snackbarHostState) { event ->
        when (event) {
            is CompareEvent.SaveFailed -> event.code
        }
    }
    CompareContent(state, actions, snackbarHostState)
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
                onRatePoint = viewModel::selectRatePoint,
                onRetry = viewModel::retry,
            )
        }
    UnusualContent(state, actions)
}

@Composable
fun MomentumScreen(route: Route.Momentum) {
    val viewModel = routeViewModel<MomentumViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions = remember(viewModel, navigator) { momentumActions(viewModel, navigator) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is MomentumEvent.OpenExpense -> navigator.navigate(Route.EditExpense(event.expenseId))

                is MomentumEvent.SaveFailed ->
                    scope.launch { snackbarHostState.showSnackbar(errorMessage(resources, event.code)) }
            }
        }
    }
    MomentumContent(state, actions, snackbarHostState)
}

private fun momentumActions(viewModel: MomentumViewModel, navigator: RouteNavigator) = MomentumActions(
    onBack = navigator::back,
    onRange = viewModel::setRange,
    onCustomRange = viewModel::setCustomRange,
    onDismiss = viewModel::dismissDialog,
    onOpenEvent = viewModel::openEvent,
    onOpenExpense = viewModel::openExpense,
    onAdjust = viewModel::openAdjust,
    onCustom = viewModel::setCustom,
    onAmount = viewModel::setAmount,
    onRemoveExcluded = viewModel::removeExcluded,
    onAddTags = viewModel::openPicker,
    picker =
    TagPickerActions(
        onToggle = viewModel::pickerToggle,
        onRemove = viewModel::pickerRemove,
        onQuery = viewModel::pickerQuery,
        onCategory = viewModel::pickerCategory,
        onDone = viewModel::confirmPicker,
        onDismiss = viewModel::dismissDialog,
    ),
    onReset = viewModel::resetAdjust,
    onDone = viewModel::saveAdjust,
    onRetry = viewModel::retry,
)

@Composable
fun ImpulseScreen(route: Route.Impulse) {
    val viewModel = routeViewModel<ImpulseViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions = remember(viewModel, navigator) { impulseActions(viewModel, navigator) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ImpulseEvent.SaveFailed ->
                    scope.launch { snackbarHostState.showSnackbar(errorMessage(resources, event.code)) }
            }
        }
    }
    ImpulseContent(state, actions, snackbarHostState)
}

private fun impulseActions(viewModel: ImpulseViewModel, navigator: RouteNavigator) = ImpulseActions(
    onBack = navigator::back,
    onRange = viewModel::setRange,
    onCustomRange = viewModel::setCustomRange,
    onDismiss = viewModel::dismissDialog,
    onMonth = viewModel::selectMonth,
    onCell = viewModel::selectCell,
    onAdjust = viewModel::openAdjust,
    onCustom = viewModel::setCustom,
    onAmount = viewModel::setAmount,
    onRemoveTag = viewModel::removeTag,
    onAddTags = viewModel::openPicker,
    picker =
    TagPickerActions(
        onToggle = viewModel::pickerToggle,
        onRemove = viewModel::pickerRemove,
        onQuery = viewModel::pickerQuery,
        onCategory = viewModel::pickerCategory,
        onDone = viewModel::confirmPicker,
        onDismiss = viewModel::dismissDialog,
    ),
    onReset = viewModel::resetAdjust,
    onDone = viewModel::saveAdjust,
    onRetry = viewModel::retry,
)

@Composable
fun ScenariosScreen(route: Route.Scenarios) {
    val viewModel = routeViewModel<ScenariosViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val back = remember(viewModel, navigator) { { if (!viewModel.back()) navigator.back() } }
    val actions = remember(viewModel, back) { scenariosActions(viewModel, back) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    BackHandler(onBack = back)
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            scope.launch {
                val token = undoOf(event)
                val undo = token != null
                snackbarHostState.currentSnackbarData?.dismiss()
                val result =
                    snackbarHostState.showSnackbar(
                        message = scenariosEventText(resources, event),
                        actionLabel = resources.getString(R.string.scenarios_undo).takeIf { undo },
                        duration = if (undo) SnackbarDuration.Long else SnackbarDuration.Short,
                    )
                if (result == SnackbarResult.ActionPerformed) token?.let(viewModel::undo)
            }
        }
    }
    ScenariosContent(state, actions, snackbarHostState)
}

private fun undoOf(event: ScenariosEvent): ScenarioUndo? = when (event) {
    is ScenariosEvent.Deleted -> event.undo
    is ScenariosEvent.Merged -> event.undo
    is ScenariosEvent.Saved, is ScenariosEvent.Failed, ScenariosEvent.StaleTags -> null
}

private fun scenariosEventText(resources: Resources, event: ScenariosEvent): String = when (event) {
    is ScenariosEvent.Saved -> resources.getString(R.string.scenarios_saved, event.name)

    is ScenariosEvent.Deleted -> resources.getString(R.string.scenarios_deleted, event.name)

    is ScenariosEvent.Merged -> {
        val added = resources.getQuantityString(R.plurals.scenarios_merged, event.added, event.added)
        if (event.kept > 0) resources.getString(R.string.scenarios_merged_kept, added, event.kept) else added
    }

    is ScenariosEvent.Failed -> errorMessage(resources, event.code)

    ScenariosEvent.StaleTags -> resources.getString(R.string.scenarios_stale_tags)
}

private fun scenariosActions(viewModel: ScenariosViewModel, back: () -> Unit) = ScenariosActions(
    onBack = back,
    onRetry = viewModel::retry,
    onNew = viewModel::openNew,
    onNewStep = viewModel::newStep,
    onStartScratch = viewModel::startScratch,
    onStartPreset = viewModel::startPreset,
    onStartSolve = viewModel::startSolve,
    onSolveText = viewModel::setSolveText,
    onLeaveBills = viewModel::setLeaveBills,
    onOpenSaved = viewModel::openSaved,
    onRenameSaved = viewModel::renameSaved,
    onDeleteSaved = viewModel::deleteSaved,
    onOpenTag = viewModel::openTag,
    onMode = viewModel::chooseMode,
    onCut = viewModel::setCut,
    onCapText = viewModel::setCapText,
    onCap = viewModel::setCap,
    onPause = viewModel::setPause,
    onRemoveChange = viewModel::removeChange,
    onCloseSheet = viewModel::closeSheet,
    onRename = viewModel::rename,
    onNameText = viewModel::setNameText,
    onConfirmName = viewModel::confirmName,
    onSave = { viewModel.save() },
    onAddSuggestions = viewModel::addSuggestions,
    onAddSolver = viewModel::addSolver,
    onMergePreset = viewModel::mergePreset,
    onMergeSolve = viewModel::mergeSolve,
    onDetails = viewModel::openDetails,
    onKeepEditing = viewModel::keepEditing,
    onDiscard = viewModel::discard,
    onSaveAndLeave = viewModel::saveAndLeave,
    onGoalText = viewModel::setGoalText,
    onSetAsideText = viewModel::setSetAsideText,
    onAdjust = viewModel::openAdjust,
    onRate = viewModel::setRate,
    onYears = viewModel::setYears,
    onResetAdjust = viewModel::resetAdjust,
    onSaveAdjust = viewModel::saveAdjust,
)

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
