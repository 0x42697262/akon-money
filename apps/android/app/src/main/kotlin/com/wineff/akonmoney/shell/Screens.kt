package com.wineff.akonmoney.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import cafe.adriel.voyager.core.screen.Screen
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import cafe.adriel.voyager.navigator.tab.CurrentTab
import cafe.adriel.voyager.navigator.tab.LocalTabNavigator
import cafe.adriel.voyager.navigator.tab.Tab
import cafe.adriel.voyager.navigator.tab.TabNavigator
import cafe.adriel.voyager.navigator.tab.TabOptions
import com.wineff.akonmoney.BuildConfig
import com.wineff.akonmoney.R
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import com.wineff.akonmoney.gallery.ComponentGallery
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.navigation.LocalBottomBarHidden
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.feature.backup.BackupScreen
import com.wineff.akonmoney.ui.feature.editor.edit.EditExpenseScreen
import com.wineff.akonmoney.ui.feature.history.HistoryScreen
import com.wineff.akonmoney.ui.feature.home.HomeScreen
import com.wineff.akonmoney.ui.feature.insights.CompareTagsScreen
import com.wineff.akonmoney.ui.feature.insights.ImpulseScreen
import com.wineff.akonmoney.ui.feature.insights.InsightDetailScreen
import com.wineff.akonmoney.ui.feature.insights.InsightsScreen
import com.wineff.akonmoney.ui.feature.insights.LifestyleInflationScreen
import com.wineff.akonmoney.ui.feature.insights.MomentumScreen
import com.wineff.akonmoney.ui.feature.insights.ProjectionScreen
import com.wineff.akonmoney.ui.feature.insights.ScenariosScreen
import com.wineff.akonmoney.ui.feature.insights.UnusualSpendingScreen
import com.wineff.akonmoney.ui.feature.more.AboutScreen
import com.wineff.akonmoney.ui.feature.more.MoreScreen
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import com.wineff.akonmoney.ui.feature.more.needsdate.NeedsDateScreen
import com.wineff.akonmoney.ui.feature.scan.capture.ScanCaptureScreen
import com.wineff.akonmoney.ui.feature.scan.processing.ScanProcessingScreen
import com.wineff.akonmoney.ui.feature.scan.review.ScanReviewScreen
import com.wineff.akonmoney.ui.feature.scan.settings.ScanningSettingsScreen
import com.wineff.akonmoney.ui.feature.settings.AdvancedScreen
import com.wineff.akonmoney.ui.feature.settings.CurrencySettingsScreen
import com.wineff.akonmoney.ui.feature.settings.DebugLogScreen
import com.wineff.akonmoney.ui.feature.settings.SettingsScreen
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountScreen
import com.wineff.akonmoney.ui.feature.sync.hub.SyncScreen
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseScreen
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverScreen
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerScreen
import com.wineff.akonmoney.ui.feature.sync.signin.SignInScreen
import com.wineff.akonmoney.ui.feature.tags.TagsScreen

val LocalSelectedTab = staticCompositionLocalOf<MutableState<Route>> { mutableStateOf(Route.Home) }

val LocalAppStoreOwner = staticCompositionLocalOf<ViewModelStoreOwner?> { null }

val LocalSyncNotices = staticCompositionLocalOf<List<ThirdPartyNotice>> { emptyList() }

val LocalSyncConfigured = staticCompositionLocalOf { false }

val LocalScanNotices = staticCompositionLocalOf<List<ThirdPartyNotice>> { emptyList() }

private data class TabSpec(
    val route: Route,
    val index: UShort,
    val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
)

private val tabSpecs =
    listOf(
        TabSpec(Route.Home, 0u, R.string.nav_home, AkonIcons.Home, AkonIcons.HomeFilled),
        TabSpec(Route.History, 1u, R.string.nav_history, AkonIcons.History, AkonIcons.History),
        TabSpec(Route.Insights, 2u, R.string.nav_insights, AkonIcons.Insights, AkonIcons.Insights),
        TabSpec(Route.More, 3u, R.string.nav_more, AkonIcons.MoreHoriz, AkonIcons.MoreHoriz),
    )

private fun specOf(route: Route): TabSpec = tabSpecs.firstOrNull { it.route == route } ?: tabSpecs.first()

private fun tabOf(route: Route): Tab = when (route) {
    Route.History -> HistoryTab
    Route.Insights -> InsightsTab
    Route.More -> MoreTab
    else -> HomeTab
}

data object TabsScreen : Screen {
    @Composable
    override fun Content() {
        val selected = LocalSelectedTab.current
        TabNavigator(tabOf(selected.value)) { tabNavigator ->
            LaunchedEffect(selected.value) { tabNavigator.current = tabOf(selected.value) }
            BackHandler(enabled = selected.value != Route.Home) { selected.value = Route.Home }
            val bottomBarHidden = LocalBottomBarHidden.current
            Scaffold(
                bottomBar = { if (!bottomBarHidden.value) BottomBar(selected) },
                contentWindowInsets = WindowInsets(0),
            ) { padding ->
                Box(modifier = Modifier.padding(padding).consumeWindowInsets(padding)) { CurrentTab() }
            }
        }
    }
}

@Composable
private fun BottomBar(selected: MutableState<Route>) {
    NavigationBar {
        tabSpecs.forEach { spec ->
            val isSelected = selected.value == spec.route
            NavigationBarItem(
                selected = isSelected,
                onClick = { selected.value = spec.route },
                modifier = Modifier.testTag(TestTags.NAV_PREFIX + screenName(spec.route)),
                icon = { Icon(if (isSelected) spec.selectedIcon else spec.icon, contentDescription = null) },
                label = { Text(text = stringResource(spec.label)) },
            )
        }
    }
}

private abstract class AppTab(private val route: Route) : Tab {
    override val options: TabOptions
        @Composable
        get() {
            val spec = specOf(route)
            return TabOptions(index = spec.index, title = stringResource(spec.label))
        }
}

private data object HomeTab : AppTab(Route.Home) {
    @Composable
    override fun Content() = HomeScreen()
}

private data object HistoryTab : AppTab(Route.History) {
    @Composable
    override fun Content() {
        val owner = LocalAppStoreOwner.current ?: checkNotNull(LocalViewModelStoreOwner.current)
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { HistoryScreen() }
    }
}

private data object InsightsTab : AppTab(Route.Insights) {
    @Composable
    override fun Content() = InsightsScreen()
}

private data object MoreTab : AppTab(Route.More) {
    @Composable
    override fun Content() {
        val navigator = LocalNavigator.currentOrThrow.parent ?: LocalNavigator.currentOrThrow
        MoreScreen(
            versionName = BuildConfig.VERSION_NAME,
            onOpenGallery = if (BuildConfig.DEBUG) ({ navigator.push(GalleryScreen) }) else null,
        )
    }
}

data class EditorScreen(val route: Route) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = EditExpenseScreen(route)
}

data object TagsRouteScreen : Screen {
    @Composable
    override fun Content() = TagsScreen()
}

data class SettingsRouteScreen(val route: Route) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = SettingsScreen(route)
}

data object CurrencyRouteScreen : Screen {
    @Composable
    override fun Content() = CurrencySettingsScreen()
}

data object AdvancedRouteScreen : Screen {
    @Composable
    override fun Content() = AdvancedScreen()
}

data object DebugLogRouteScreen : Screen {
    @Composable
    override fun Content() = DebugLogScreen()
}

data object LifestyleInflationRouteScreen : Screen {
    @Composable
    override fun Content() = LifestyleInflationScreen()
}

data object ProjectionRouteScreen : Screen {
    @Composable
    override fun Content() = ProjectionScreen()
}

data object CompareTagsRouteScreen : Screen {
    @Composable
    override fun Content() = CompareTagsScreen()
}

data object UnusualSpendingRouteScreen : Screen {
    @Composable
    override fun Content() = UnusualSpendingScreen()
}

data object AboutRouteScreen : Screen {
    @Composable
    override fun Content() = AboutScreen(
        AboutVersion(BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong()),
        LocalSyncNotices.current,
        LocalSyncConfigured.current,
        LocalScanNotices.current,
    )
}

data class InsightDetailRouteScreen(val route: Route.InsightDetail) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = InsightDetailScreen(route)
}

data class MomentumRouteScreen(val route: Route.Momentum) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = MomentumScreen(route)
}

data class ImpulseRouteScreen(val route: Route.Impulse) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = ImpulseScreen(route)
}

data class ScenariosRouteScreen(val route: Route.Scenarios) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = ScenariosScreen(route)
}

data object BackupRouteScreen : Screen {
    @Composable
    override fun Content() = BackupScreen()
}

data object NeedsDateRouteScreen : Screen {
    @Composable
    override fun Content() = NeedsDateScreen()
}

data object SyncRouteScreen : Screen {
    @Composable
    override fun Content() = SyncScreen()
}

data object SyncCreateRouteScreen : Screen {
    @Composable
    override fun Content() = CreateAccountScreen()
}

data object SyncChangePassphraseRouteScreen : Screen {
    @Composable
    override fun Content() = ChangePassphraseScreen()
}

data object SyncResetRouteScreen : Screen {
    @Composable
    override fun Content() = ResetServerScreen()
}

data class SyncSignInRouteScreen(val route: Route.SyncSignIn) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = SignInScreen(route)
}

data class SyncRecoverRouteScreen(val route: Route.SyncRecover) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = RecoverScreen(route)
}

data class ScanCaptureRouteScreen(val route: Route.ScanCapture) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = ScanCaptureScreen(route)
}

data object ScanProcessingRouteScreen : Screen {
    @Composable
    override fun Content() = ScanProcessingScreen()
}

data object ScanReviewRouteScreen : Screen {
    @Composable
    override fun Content() = ScanReviewScreen()
}

data object ScanningSettingsRouteScreen : Screen {
    @Composable
    override fun Content() = ScanningSettingsScreen()
}

data object GalleryScreen : Screen {
    @Composable
    override fun Content() = ComponentGallery()
}
