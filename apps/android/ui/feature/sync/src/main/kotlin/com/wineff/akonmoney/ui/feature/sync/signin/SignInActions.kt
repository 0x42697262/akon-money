package com.wineff.akonmoney.ui.feature.sync.signin

import androidx.compose.runtime.Stable
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions

@Stable
class SignInActions(
    val onBack: () -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onSignIn: () -> Unit = {},
    val onForgot: () -> Unit = {},
    val onConfirmReplace: () -> Unit = {},
    val onConfirmBecome: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    val onMakeNewKey: () -> Unit = {},
    val onRetrySync: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val key: KeyActions = KeyActions(),
)
