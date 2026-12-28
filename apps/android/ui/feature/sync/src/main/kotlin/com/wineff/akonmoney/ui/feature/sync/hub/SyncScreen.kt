package com.wineff.akonmoney.ui.feature.sync.hub

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import kotlinx.coroutines.launch

@Composable
fun SyncScreen() {
    val viewModel = routeViewModel<SyncViewModel>(Route.Sync)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event -> scope.launch { snackbarHostState.showSnackbar(hubText(resources, event)) } }
    }
    val actions =
        remember(viewModel, navigator) {
            SyncActions(
                onBack = navigator::back,
                onRetry = viewModel::retry,
                onCreate = { navigator.navigate(Route.SyncCreateAccount) },
                onSignIn = { name ->
                    val known = viewModel.state.value.status?.accountName.orEmpty()
                    navigator.navigate(Route.SyncSignIn(name.ifEmpty { known }))
                },
                onSyncNow = viewModel::syncNow,
                onReset = { navigator.navigate(Route.SyncResetServer) },
                onChangePassphrase = { navigator.navigate(Route.SyncChangePassphrase) },
                onReloadDevices = viewModel::reloadDevices,
                onRemove = viewModel::openRemove,
                onReason = viewModel::setRemoveReason,
                onReplaceKey = viewModel::openReplaceKey,
                onRotate = viewModel::openRotate,
                onSignOut = viewModel::openSignOut,
                onDelete = viewModel::openDelete,
                onPrivacy = viewModel::openPrivacy,
                onFinishSignOut = viewModel::finishSignOut,
                onKeepData = viewModel::keepDataAfterDeletion,
                onConfirmDialog = viewModel::confirmDialog,
                onDismissDialog = viewModel::dismissDialog,
                onSchedule = { navigator.navigate(Route.SettingsSync) },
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
    SyncContent(
        state = state,
        passphrase = viewModel.dialogPassphrase,
        deleteWord = viewModel.deleteWord,
        lastGroup = viewModel.lastGroup,
        serverAddress = viewModel.serverAddress,
        actions = actions,
        snackbarHostState = snackbarHostState,
    )
}

private fun hubText(resources: Resources, event: HubEvent): String = when (event) {
    is HubEvent.Failed -> errorMessage(resources, event.code)

    is HubEvent.Notice ->
        when (val notice = event.notice) {
            is HubNotice.Synced ->
                if (notice.pulled == 0L && notice.pushed == 0L) {
                    resources.getString(R.string.sync_up_to_date_toast)
                } else {
                    resources.getString(
                        R.string.sync_synced_toast,
                        resources.getQuantityString(R.plurals.sync_received, notice.pulled.toCount(), notice.pulled),
                        resources.getQuantityString(R.plurals.sync_sent, notice.pushed.toCount(), notice.pushed),
                    )
                }

            HubNotice.DeviceRemoved -> resources.getString(R.string.sync_device_removed_toast)

            HubNotice.KeyConfirmed -> resources.getString(R.string.sync_key_saved_toast)

            HubNotice.SignedOut -> resources.getString(R.string.sync_signed_out_toast)

            HubNotice.AccountDeleted -> resources.getString(R.string.sync_account_deleted_toast)
        }
}
