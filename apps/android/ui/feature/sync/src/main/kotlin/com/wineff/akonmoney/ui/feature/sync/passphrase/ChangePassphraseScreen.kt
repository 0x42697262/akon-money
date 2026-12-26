package com.wineff.akonmoney.ui.feature.sync.passphrase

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
import com.wineff.akonmoney.ui.feature.sync.R
import kotlinx.coroutines.launch

@Composable
fun ChangePassphraseScreen() {
    val viewModel = routeViewModel<ChangePassphraseViewModel>(Route.SyncChangePassphrase)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                is ChangePassphraseEvent.Changed -> {
                    val text =
                        if (event.signedOutOthers) {
                            R.string.sync_changed_signed_out_toast
                        } else {
                            R.string.sync_changed_toast
                        }
                    scope.launch { snackbarHostState.showSnackbar(resources.getString(text)) }
                    navigator.back()
                }
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            ChangePassphraseActions(
                onBack = navigator::back,
                onSignOutOthers = viewModel::setSignOutOthers,
                onSave = viewModel::save,
            )
        }
    ChangePassphraseContent(
        state = state,
        fields =
        remember(viewModel) {
            ChangePassphraseFields(viewModel.current, viewModel.passphrase, viewModel.confirmation)
        },
        actions = actions,
        snackbarHostState = snackbarHostState,
    )
}
