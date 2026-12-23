package com.wineff.akonmoney.ui.feature.more.needsdate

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
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.more.R
import kotlinx.coroutines.launch
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun NeedsDateScreen() {
    val viewModel = routeViewModel<NeedsDateViewModel>(Route.NeedsDate)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            val message =
                when (event) {
                    NeedsDateEvent.Saved -> resources.getString(R.string.needs_date_saved)
                    is NeedsDateEvent.SaveFailed -> resources.getString(CoreR.string.error_save)
                }
            scope.launch { snackbarHostState.showSnackbar(message) }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            NeedsDateActions(
                onBack = navigator::back,
                onPick = viewModel::pickDate,
                onDate = viewModel::setDate,
                onDismiss = viewModel::dismiss,
                onRetry = viewModel::retry,
            )
        }
    NeedsDateContent(state = state, actions = actions, snackbarHostState = snackbarHostState)
}
