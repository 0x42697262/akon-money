package com.wineff.akonmoney.shell

import android.graphics.Color
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.LocalActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.Navigator
import cafe.adriel.voyager.navigator.NavigatorDisposeBehavior
import cafe.adriel.voyager.transitions.SlideTransition
import com.wineff.akonmoney.AppContainer
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import com.wineff.akonmoney.ui.core.components.LocalSwipeDelete
import com.wineff.akonmoney.ui.core.components.chart.LocalChartSelectMode
import com.wineff.akonmoney.ui.core.components.row.LocalRowAppearance
import com.wineff.akonmoney.ui.core.components.row.RowAppearance
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.LocalMaterialSymbols
import com.wineff.akonmoney.ui.core.icons.LocalTagIcons
import com.wineff.akonmoney.ui.core.icons.MaterialSymbolTable
import com.wineff.akonmoney.ui.core.icons.MaterialSymbols
import com.wineff.akonmoney.ui.core.navigation.ExpenseUndo
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.LocalBottomBarHidden
import com.wineff.akonmoney.ui.core.navigation.LocalExpenseUndo
import com.wineff.akonmoney.ui.core.navigation.LocalHistorySeed
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import com.wineff.akonmoney.ui.feature.editor.add.AddExpenseSheet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun AkonApp(container: AppContainer) {
    val preferencesFlow =
        remember(container) { rootPreferences(container.preferences.preferences()) }
    val preferences by preferencesFlow.collectAsStateWithLifecycle(initialValue = null)
    val resources = LocalResources.current
    val symbols by produceState(MaterialSymbolTable.Empty, resources) { value = MaterialSymbols.load(resources) }
    val current = preferences ?: return
    val themeMode = ThemeMode.valueOf(current.themeMode.name)
    SystemBarsEffect(themeMode)
    AkonTheme(
        themeMode = themeMode,
        preset = ThemePreset.valueOf(current.themePreset.name),
        pureBlack = current.pureBlack,
        dynamicColor = current.dynamicColor,
    ) {
        CompositionLocalProvider(
            LocalSwipeDelete provides current.swipeDelete,
            LocalChartSelectMode provides current.chartSelectMode,
            LocalTagIcons provides current.tagIcons,
            LocalRowAppearance provides RowAppearance.of(current),
            LocalMaterialSymbols provides symbols,
        ) {
            AppShell(container)
        }
    }
}

@Composable
private fun AppShell(container: AppContainer) {
    val factory = remember(container) { AppViewModelFactory(container, container.clock) }
    val snackbarHostState = remember { SnackbarHostState() }
    val selectedTab = rememberSaveable { mutableStateOf<Route>(Route.Home) }
    var sheet by rememberSaveable { mutableStateOf<Route.AddExpense?>(null) }
    var sheetId by rememberSaveable { mutableIntStateOf(0) }
    val sheetStores = viewModel<SheetStores>()
    val undo = rememberExpenseUndo(container, snackbarHostState)
    val bottomBarHidden = remember { mutableStateOf(false) }
    val historySeed = remember { mutableStateOf<HistorySeed?>(null) }
    val notices by produceState(emptyList<ThirdPartyNotice>(), container) {
        value = withContext(Dispatchers.IO) { container.sync.notices() }
    }
    val appStoreOwner = checkNotNull(LocalViewModelStoreOwner.current)
    LaunchedEffect(selectedTab.value) { logScreenOpen(container.debugLog, selectedTab.value) }

    CompositionLocalProvider(
        LocalViewModelFactory provides factory,
        LocalSnackbarHostState provides snackbarHostState,
        LocalExpenseUndo provides undo,
        LocalSelectedTab provides selectedTab,
        LocalBottomBarHidden provides bottomBarHidden,
        LocalAppStoreOwner provides appStoreOwner,
        LocalHistorySeed provides historySeed,
        LocalSyncNotices provides notices,
        LocalSyncConfigured provides container.sync.configured,
    ) {
        Navigator(
            screen = TabsScreen,
            disposeBehavior = NavigatorDisposeBehavior(disposeNestedNavigators = false, disposeSteps = true),
        ) { navigator ->
            val routeNavigator =
                remember(navigator) {
                    AppRouteNavigator(navigator, selectedTab, historySeed, container.debugLog) { route ->
                        sheetId += 1
                        sheet = route
                    }
                }
            CompositionLocalProvider(LocalRouteNavigator provides routeNavigator) {
                SlideTransition(navigator)
                sheet?.let { route ->
                    val id = sheetId
                    val owner = rememberSheetOwner(id, sheetStores)
                    CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                        AddExpenseSheet(route = route) {
                            sheet = null
                            sheetStores.release(id)
                        }
                    }
                }
            }
        }
    }
}

private val pushedScreens: Map<Route, Screen> =
    mapOf(
        Route.Tags to TagsRouteScreen,
        Route.SettingsAdvanced to AdvancedRouteScreen,
        Route.SettingsCurrency to CurrencyRouteScreen,
        Route.DebugLog to DebugLogRouteScreen,
        Route.LifestyleInflation to LifestyleInflationRouteScreen,
        Route.Projection to ProjectionRouteScreen,
        Route.CompareTags to CompareTagsRouteScreen,
        Route.UnusualSpending to UnusualSpendingRouteScreen,
        Route.About to AboutRouteScreen,
        Route.Backup to BackupRouteScreen,
        Route.NeedsDate to NeedsDateRouteScreen,
        Route.Sync to SyncRouteScreen,
        Route.SyncCreateAccount to SyncCreateRouteScreen,
        Route.SyncChangePassphrase to SyncChangePassphraseRouteScreen,
        Route.SyncResetServer to SyncResetRouteScreen,
    )

internal class AppRouteNavigator(
    private val navigator: Navigator,
    private val selectedTab: MutableState<Route>,
    private val historySeed: MutableState<HistorySeed?>,
    private val log: DebugLogRepository,
    private val openSheet: (Route.AddExpense) -> Unit,
) : RouteNavigator {
    override fun navigate(route: Route) {
        logScreenOpen(log, route)
        when (route) {
            is Route.AddExpense -> openSheet(route)

            is Route.EditExpense, is Route.NewExpenseForm -> navigator.push(EditorScreen(route))

            Route.Settings,
            Route.SettingsAppearance,
            Route.SettingsGeneral,
            Route.SettingsTags,
            Route.SettingsSync,
            -> navigator.push(SettingsRouteScreen(route))

            is Route.InsightDetail -> navigator.push(InsightDetailRouteScreen(route))

            is Route.Momentum -> navigator.push(MomentumRouteScreen(route))

            is Route.Impulse -> navigator.push(ImpulseRouteScreen(route))

            is Route.Scenarios -> navigator.push(ScenariosRouteScreen(route))

            is Route.SyncSignIn -> navigator.push(SyncSignInRouteScreen(route))

            is Route.SyncRecover -> navigator.push(SyncRecoverRouteScreen(route))

            is Route.HistoryFiltered -> {
                historySeed.value = route.seed
                navigator.popUntilRoot()
                selectedTab.value = Route.History
            }

            Route.Home, Route.History, Route.Insights, Route.More -> {
                navigator.popUntilRoot()
                selectedTab.value = route
            }

            Route.Tags,
            Route.SettingsAdvanced,
            Route.SettingsCurrency,
            Route.DebugLog,
            Route.LifestyleInflation,
            Route.Projection,
            Route.CompareTags,
            Route.UnusualSpending,
            Route.About,
            Route.Backup,
            Route.NeedsDate,
            Route.Sync,
            Route.SyncCreateAccount,
            Route.SyncChangePassphrase,
            Route.SyncResetServer,
            -> navigator.push(pushedScreens.getValue(route))
        }
    }

    override fun back() {
        if (navigator.canPop) navigator.pop()
    }

    override fun backTo(route: Route) {
        val target = pushedScreens[route]
        if (target != null && navigator.items.contains(target)) {
            navigator.popUntil { it == target }
        } else {
            back()
        }
    }
}

@Composable
private fun rememberExpenseUndo(container: AppContainer, snackbarHostState: SnackbarHostState): ExpenseUndo {
    val scope = rememberCoroutineScope()
    val resources = LocalResources.current
    return remember(container, snackbarHostState, resources) {
        ExpenseUndo { deleted ->
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                val result =
                    snackbarHostState.showSnackbar(
                        message = resources.getQuantityString(
                            CoreR.plurals.expenses_deleted,
                            deleted.size,
                            deleted.size,
                        ),
                        actionLabel = resources.getString(CoreR.string.action_undo),
                        duration = SnackbarDuration.Long,
                    )
                if (result == SnackbarResult.ActionPerformed) {
                    try {
                        container.expenses.restoreMany(deleted)
                    } catch (error: DomainError) {
                        snackbarHostState.showSnackbar(errorMessage(resources, error.code))
                    }
                }
            }
        }
    }
}

@Composable
private fun SystemBarsEffect(themeMode: ThemeMode) {
    val activity = LocalActivity.current as? ComponentActivity ?: return
    val dark =
        when (themeMode) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }
    LaunchedEffect(activity, dark) {
        val style =
            if (dark) {
                SystemBarStyle.dark(Color.TRANSPARENT)
            } else {
                SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
            }
        activity.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
}
