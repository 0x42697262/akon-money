package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.runtime.Stable
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions

@Stable
class SyncActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onSignIn: (String) -> Unit = {},
    val onSyncNow: () -> Unit = {},
    val onReset: () -> Unit = {},
    val onChangePassphrase: () -> Unit = {},
    val onReloadDevices: () -> Unit = {},
    val onRemove: (String) -> Unit = {},
    val onReason: (RemoveReason) -> Unit = {},
    val onReplaceKey: () -> Unit = {},
    val onRotate: () -> Unit = {},
    val onSignOut: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onPrivacy: () -> Unit = {},
    val onFinishSignOut: () -> Unit = {},
    val onKeepData: () -> Unit = {},
    val onConfirmDialog: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    val onSchedule: () -> Unit = {},
    val key: KeyActions = KeyActions(),
)
