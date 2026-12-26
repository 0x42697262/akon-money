package com.wineff.akonmoney.ui.feature.sync.signin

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
fun SignInScreen(route: Route.SyncSignIn) {
    val viewModel = routeViewModel<SignInViewModel>(route)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                SignInEvent.Finished -> navigator.backTo(Route.Sync)
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            SignInActions(
                onBack = navigator::back,
                onNameChange = viewModel::onNameChange,
                onSignIn = viewModel::signIn,
                onForgot = { navigator.navigate(Route.SyncRecover(viewModel.state.value.accountName.trim())) },
                onConfirmReplace = viewModel::confirmReplace,
                onConfirmBecome = viewModel::confirmBecomeAccountData,
                onDismissDialog = viewModel::dismissDialog,
                onMakeNewKey = viewModel::makeNewKey,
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
    SignInContent(
        state = state,
        passphrase = viewModel.passphrase,
        lastGroup = viewModel.lastGroup,
        serverAddress = viewModel.serverAddress,
        actions = actions,
        snackbarHostState = LocalSnackbarHostState.current,
    )
}
