package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel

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
                        MoreItem.Gallery -> onOpenGallery?.invoke()
                        else -> viewModel.showComingSoon(item)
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
