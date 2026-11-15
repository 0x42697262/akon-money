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
import com.wineff.akonmoney.gallery.ComponentGallery
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.EmptyScreenAction
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.navigation.LocalBottomBarHidden
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.feature.editor.edit.EditExpenseScreen
import com.wineff.akonmoney.ui.feature.history.HistoryScreen
import com.wineff.akonmoney.ui.feature.home.HomeScreen

val LocalSelectedTab = staticCompositionLocalOf<MutableState<Route>> { mutableStateOf(Route.Home) }

val LocalAppStoreOwner = staticCompositionLocalOf<ViewModelStoreOwner?> { null }

private data class TabSpec(
    val route: Route,
    val index: UShort,
    val label: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val tag: String,
)

private val tabSpecs =
    listOf(
        TabSpec(Route.Home, 0u, R.string.nav_home, AkonIcons.Home, AkonIcons.HomeFilled, "home"),
        TabSpec(Route.History, 1u, R.string.nav_history, AkonIcons.History, AkonIcons.History, "history"),
        TabSpec(Route.Insights, 2u, R.string.nav_insights, AkonIcons.Insights, AkonIcons.Insights, "insights"),
        TabSpec(Route.More, 3u, R.string.nav_more, AkonIcons.MoreHoriz, AkonIcons.MoreHoriz, "more"),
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
                modifier = Modifier.testTag(TestTags.NAV_PREFIX + spec.tag),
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
    override fun Content() = PlaceholderScreen(showGallery = false)
}

private data object MoreTab : AppTab(Route.More) {
    @Composable
    override fun Content() = PlaceholderScreen(showGallery = BuildConfig.DEBUG)
}

@Composable
private fun PlaceholderScreen(showGallery: Boolean) {
    val navigator = LocalNavigator.currentOrThrow.parent ?: LocalNavigator.currentOrThrow
    Scaffold(snackbarHostState = LocalSnackbarHostState.current) { padding ->
        EmptyScreen(
            title = stringResource(R.string.placeholder_title),
            modifier = Modifier.padding(padding),
            icon = AkonIcons.Info,
            actions =
            if (showGallery) {
                listOf(
                    EmptyScreenAction(
                        title = stringResource(R.string.placeholder_open_gallery),
                        icon = AkonIcons.Palette,
                        onClick = { navigator.push(GalleryScreen) },
                    ),
                )
            } else {
                emptyList()
            },
        )
    }
}

data class EditorScreen(val route: Route) : Screen {
    override val key: String = route.toString()

    @Composable
    override fun Content() = EditExpenseScreen(route)
}

data object GalleryScreen : Screen {
    @Composable
    override fun Content() = ComponentGallery()
}
