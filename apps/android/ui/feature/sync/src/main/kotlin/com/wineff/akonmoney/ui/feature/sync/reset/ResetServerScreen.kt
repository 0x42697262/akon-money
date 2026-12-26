package com.wineff.akonmoney.ui.feature.sync.reset

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions

@Composable
fun ResetServerScreen() {
    val viewModel = routeViewModel<ResetServerViewModel>(Route.SyncResetServer)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val accountName by viewModel.accountName.collectAsStateWithLifecycle(null)
    val navigator = LocalRouteNavigator.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                ResetEvent.Finished -> navigator.backTo(Route.Sync)
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            ResetActions(
                onBack = navigator::back,
                onMethod = viewModel::setMethod,
                onReset = viewModel::reset,
                onKeep = viewModel::keepPassphrase,
                onDismissKeep = viewModel::dismissKeep,
                key =
                KeyActions(
                    onStored = viewModel::keyStored,
                    onShowAgain = viewModel::showKeyAgain,
                    onConfirm = viewModel::confirmKey,
                    onAskLeave = viewModel::askToLeaveKey,
                    onStay = viewModel::stayOnKey,
                    onLeave = viewModel::leaveKey,
                ),
            )
        }
    ResetServerContent(
        state = state,
        fields =
        remember(viewModel) {
            ResetFields(viewModel.credential, viewModel.passphrase, viewModel.confirmation, viewModel.lastGroup)
        },
        accountName = accountName,
        serverAddress = viewModel.serverAddress,
        actions = actions,
        snackbarHostState = LocalSnackbarHostState.current,
    )
}
