package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.more.about.AboutContent
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import com.wineff.akonmoney.ui.feature.more.income.IncomeActions
import com.wineff.akonmoney.ui.feature.more.income.IncomeContent
import com.wineff.akonmoney.ui.feature.more.income.IncomeViewModel

@Composable
fun MoreScreen(versionName: String, onOpenGallery: (() -> Unit)?) {
    val viewModel = routeViewModel<MoreViewModel>(Route.More)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator, onOpenGallery) {
            MoreActions(
                onOpen = { item ->
                    when (item) {
                        MoreItem.Tags -> navigator.navigate(Route.Tags)
                        MoreItem.Income -> navigator.navigate(Route.Income)
                        MoreItem.Settings -> navigator.navigate(Route.Settings)
                        MoreItem.DebugLog -> navigator.navigate(Route.DebugLog)
                        MoreItem.About -> navigator.navigate(Route.About)
                        MoreItem.Gallery -> onOpenGallery?.invoke()
                        MoreItem.Backup -> navigator.navigate(Route.Backup)
                    }
                },
                onDismiss = viewModel::dismiss,
            )
        }
    MoreContent(
        state = state,
        actions = actions,
        versionName = versionName,
        showGallery = onOpenGallery != null,
        snackbarHostState = LocalSnackbarHostState.current,
    )
}

@Composable
fun IncomeScreen() {
    val viewModel = routeViewModel<IncomeViewModel>(Route.Income)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val actions =
        remember(viewModel, navigator) {
            IncomeActions(onBack = navigator::back, onBefore = viewModel::setBefore, onNow = viewModel::setNow)
        }
    IncomeContent(state, actions)
}

@Composable
fun AboutScreen(version: AboutVersion) {
    val navigator = LocalRouteNavigator.current
    AboutContent(version = version, onBack = navigator::back)
}
