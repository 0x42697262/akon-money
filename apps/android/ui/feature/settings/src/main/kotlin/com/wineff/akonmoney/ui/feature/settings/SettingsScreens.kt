package com.wineff.akonmoney.ui.feature.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedActions
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedContent
import com.wineff.akonmoney.ui.feature.settings.advanced.AdvancedViewModel
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogActions
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogContent
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogEvent
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogViewModel
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencyEvent
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsActions
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsContent
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsViewModel
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.core.R as CoreR

private val PreferencePages =
    setOf(Route.SettingsAppearance, Route.SettingsGeneral, Route.SettingsTags, Route.SettingsSync)

@Composable
fun SettingsScreen(route: Route) {
    val viewModel = routeViewModel<SettingsViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions = remember(viewModel, navigator) { settingsActions(viewModel, navigator) }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(CoreR.string.error_save)) }
        }
    }
    SettingsRouteContent(route, state, actions, snackbarHostState)
}

@Composable
internal fun SettingsRouteContent(
    route: Route,
    state: SettingsState,
    actions: SettingsActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    when {
        route !in PreferencePages -> SettingsRootContent(actions, snackbarHostState)
        state.load == LoadState.Error -> SettingsErrorContent(actions)
        route == Route.SettingsAppearance -> AppearanceContent(state, actions)
        route == Route.SettingsGeneral -> GeneralContent(state, actions)
        route == Route.SettingsSync -> SyncSettingsContent(state, actions)
        else -> TagsSettingsContent(state, actions)
    }
}

internal fun settingsActions(viewModel: SettingsViewModel, navigator: RouteNavigator) = SettingsActions(
    onBack = navigator::back,
    onRetry = viewModel::retry,
    onOpen = { item ->
        when (item) {
            SettingsItem.Appearance -> navigator.navigate(Route.SettingsAppearance)
            SettingsItem.General -> navigator.navigate(Route.SettingsGeneral)
            SettingsItem.Tags -> navigator.navigate(Route.SettingsTags)
            SettingsItem.Advanced -> navigator.navigate(Route.SettingsAdvanced)
            SettingsItem.Currency -> navigator.navigate(Route.SettingsCurrency)
            SettingsItem.Scanning -> navigator.navigate(Route.SettingsScanning)
            SettingsItem.Backup -> navigator.navigate(Route.Backup)
        }
    },
    onThemeMode = viewModel::setThemeMode,
    onTheme = viewModel::setTheme,
    onPureBlack = viewModel::setPureBlack,
    onHomeStart = viewModel::setHomeStart,
    onHistoryStart = viewModel::setHistoryStart,
    onWeekStart = viewModel::setWeekStart,
    onShowIds = viewModel::setShowTransactionIds,
    onUnusualFactor = viewModel::setUnusualDayFactor,
    onUnusualMax = viewModel::setUnusualDayMax,
    onEditableIds = viewModel::setModifiableTagIds,
    onMostUsed = viewModel::setMostUsedTagCount,
    onSwipeDelete = viewModel::setSwipeDelete,
    onMonthlyRange = viewModel::setInsightsMonthlyRange,
    onRowStyle = viewModel::setRowStyle,
    onTagIcons = viewModel::setTagIconsMode,
    onRepeatLabel = viewModel::setRepeatLabel,
    onChartSelectMode = viewModel::setChartSelectMode,
    onAddButtonStyle = viewModel::setAddButtonStyle,
    onPayeeTagMode = viewModel::setPayeeTagMode,
    onBreakdownGroupBy = viewModel::setBreakdownGroupBy,
    onEmptyNoteMode = viewModel::setEmptyNoteMode,
    onEmptyNoteText = viewModel::setEmptyNoteText,
    onHeaderTapFilter = viewModel::setHeaderTapFilter,
    onMomentum = { navigator.navigate(Route.Momentum(adjust = true)) },
    onImpulse = { navigator.navigate(Route.Impulse(adjust = true)) },
    onScenarios = { navigator.navigate(Route.Scenarios(adjust = true)) },
    onSyncSchedule = viewModel::setSyncSchedule,
    onSyncAccount = { navigator.navigate(Route.Sync) },
)

@Composable
fun CurrencySettingsScreen() {
    val viewModel = routeViewModel<CurrencySettingsViewModel>(Route.SettingsCurrency)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is CurrencyEvent.Switched -> {
                    val message =
                        resources.getQuantityString(
                            R.plurals.currency_switched,
                            event.updated,
                            event.currency.code,
                            event.updated,
                        )
                    scope.launch { snackbarHostState.showSnackbar(message) }
                }

                is CurrencyEvent.SaveFailed ->
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(CoreR.string.error_save)) }
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            CurrencySettingsActions(
                onBack = navigator::back,
                onOpenMainPicker = viewModel::openMainPicker,
                onPickMain = viewModel::pickMain,
                onConfirmSwitch = viewModel::confirmSwitch,
                onCancelSwitch = viewModel::cancelSwitch,
                onDismiss = viewModel::dismiss,
                onOnlineRates = viewModel::setOnlineRates,
                onOpenAddSheetPicker = viewModel::openAddSheetPicker,
                onToggleAddSheet = viewModel::toggleAddSheet,
                onSaveAddSheet = viewModel::saveAddSheet,
                onRetry = viewModel::retry,
            )
        }
    CurrencySettingsContent(state, actions, snackbarHostState)
}

@Composable
fun AdvancedScreen() {
    val viewModel = routeViewModel<AdvancedViewModel>(Route.SettingsAdvanced)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            AdvancedActions(
                onBack = navigator::back,
                onLogging = viewModel::setLogging,
                onOpenLog = { navigator.navigate(Route.DebugLog) },
                onRetry = viewModel::retry,
            )
        }
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.settings_debug_switch_error)) }
        }
    }
    AdvancedContent(state, actions, snackbarHostState)
}

@Composable
fun DebugLogScreen() {
    val viewModel = routeViewModel<DebugLogViewModel>(Route.DebugLog)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    val exporter =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(SettingsConstants.EXPORT_MIME_TYPE)) {
            it?.let { uri -> viewModel.export(uri.toString()) }
        }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message =
                when (event) {
                    DebugLogEvent.Exported -> R.string.debug_log_exported
                    DebugLogEvent.Cleared -> R.string.debug_log_cleared
                    DebugLogEvent.Failed -> R.string.debug_log_error
                }
            scope.launch { snackbarHostState.showSnackbar(resources.getString(message)) }
        }
    }
    LaunchedEffect(state.lines.size) {
        if (state.lines.isNotEmpty()) listState.scrollToItem(SettingsConstants.LOG_HEADER_ITEMS + state.lines.lastIndex)
    }
    val actions =
        remember(viewModel, navigator, exporter, resources) {
            DebugLogActions(
                onBack = navigator::back,
                onLogging = viewModel::setLogging,
                onExport = { exporter.launch(resources.getString(R.string.debug_log_file_name)) },
                onAskClear = viewModel::askClear,
                onDismissClear = viewModel::dismissClear,
                onConfirmClear = viewModel::confirmClear,
                onRetry = viewModel::retry,
            )
        }
    DebugLogContent(state, actions, snackbarHostState, listState)
}
