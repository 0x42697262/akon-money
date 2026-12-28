package com.wineff.akonmoney.ui.feature.sync.create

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
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import kotlinx.coroutines.launch

@Composable
fun CreateAccountScreen() {
    val viewModel = routeViewModel<CreateAccountViewModel>(Route.SyncCreateAccount)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                CreateEvent.Finished -> navigator.backTo(Route.Sync)

                is CreateEvent.SettingRemoved ->
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            resources.getString(R.string.sync_oversized_removed, event.backupFileName),
                        )
                    }
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            CreateActions(
                onBack = navigator::back,
                onNameChange = viewModel::onNameChange,
                onCreate = viewModel::create,
                onSignInInstead = { navigator.navigate(Route.SyncSignIn(viewModel.state.value.accountName.trim())) },
                onMakeNewKey = viewModel::makeNewKey,
                onRetrySync = viewModel::retrySync,
                onFinish = viewModel::finish,
                onRemoveSetting = viewModel::removeSetting,
                onAskRemoveSetting = viewModel::askRemoveSetting,
                onCancelRemoveSetting = viewModel::cancelRemoveSetting,
                onDismissOversized = viewModel::dismissOversized,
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
    CreateAccountContent(
        state = state,
        fields = remember(viewModel) {
            CreateFields(viewModel.passphrase, viewModel.confirmation, viewModel.lastGroup, viewModel.invite)
        },
        serverAddress = viewModel.serverAddress,
        actions = actions,
        snackbarHostState = snackbarHostState,
    )
}
