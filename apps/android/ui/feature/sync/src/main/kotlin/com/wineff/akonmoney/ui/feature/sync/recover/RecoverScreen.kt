package com.wineff.akonmoney.ui.feature.sync.recover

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
fun RecoverScreen(route: Route.SyncRecover) {
    val viewModel = routeViewModel<RecoverViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                RecoverEvent.Finished -> navigator.backTo(Route.Sync)
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            RecoverActions(
                onBack = navigator::back,
                onNameChange = viewModel::onNameChange,
                onCheckKey = viewModel::checkKey,
                onBackToKey = viewModel::backToKey,
                onRecover = viewModel::recover,
                onConfirmReplace = viewModel::confirmReplace,
                onConfirmBecome = viewModel::confirmBecomeAccountData,
                onDismissDialog = viewModel::dismissDialog,
                onChoose = viewModel::choose,
                onKeepKey = viewModel::keepKey,
                onRetrySync = viewModel::retrySync,
                onFinish = viewModel::finish,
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
    RecoverContent(
        state = state,
        fields =
        remember(viewModel) {
            RecoverFields(viewModel.recoveryKey, viewModel.newPassphrase, viewModel.confirmation, viewModel.lastGroup)
        },
        serverAddress = viewModel.serverAddress,
        actions = actions,
        snackbarHostState = LocalSnackbarHostState.current,
    )
}
