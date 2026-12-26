package com.wineff.akonmoney.ui.feature.sync.signin

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.BecomeAccountDataDialog
import com.wineff.akonmoney.ui.feature.sync.common.Body
import com.wineff.akonmoney.ui.feature.sync.common.ErrorLine
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncPage
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyLostPage
import com.wineff.akonmoney.ui.feature.sync.common.KeyPage
import com.wineff.akonmoney.ui.feature.sync.common.NameField
import com.wineff.akonmoney.ui.feature.sync.common.NoteCard
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.ReplaceDataDialog
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SecureWindow
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage
import com.wineff.akonmoney.ui.feature.sync.common.isNameError
import com.wineff.akonmoney.ui.feature.sync.common.stageTransition

@Composable
fun SignInContent(
    state: SignInState,
    passphrase: TextFieldState,
    lastGroup: TextFieldState,
    serverAddress: String?,
    actions: SignInActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    val key = state.key
    AnimatedContent(
        targetState = state.stage,
        contentKey = { it::class },
        transitionSpec = stageTransition(),
    ) { stage ->
        when (stage) {
            is SignInStage.Form -> SignInForm(state, stage, passphrase, actions, snackbarHostState)

            SignInStage.Downloading ->
                FirstSyncPage(FirstSync.Running(FirstSyncDirection.Download, DOWNLOADING), {}, {})

            SignInStage.Key ->
                if (key !=
                    null
                ) {
                    KeyPage(key, lastGroup, state.accountName, serverAddress, actions.key, snackbarHostState)
                }

            is SignInStage.KeyLost -> KeyLostPage(
                passphrase,
                stage.busy,
                stage.error,
                actions.onMakeNewKey,
                actions.onFinish,
            )

            is SignInStage.Syncing -> FirstSyncPage(stage.sync, actions.onRetrySync, actions.onFinish)
        }
    }
    when (state.dialog) {
        SignInDialog.ReplaceData -> ReplaceDataDialog(actions.onConfirmReplace, actions.onDismissDialog)
        SignInDialog.BecomeAccountData -> BecomeAccountDataDialog(actions.onConfirmBecome, actions.onDismissDialog)
        null -> Unit
    }
}

private val DOWNLOADING = Arrival.Joined(null)

@Composable
private fun SignInForm(
    state: SignInState,
    stage: SignInStage.Form,
    passphrase: TextFieldState,
    actions: SignInActions,
    snackbarHostState: SnackbarHostState?,
) {
    SecureWindow()
    BackHandler(enabled = stage.busy) {}
    val error = stage.error
    SyncPage(
        title = stringResource(R.string.sync_sign_in_title),
        onBack = actions.onBack.takeUnless { stage.busy },
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_SIGN_IN,
    ) {
        Body(text = stringResource(R.string.sync_sign_in_intro))
        NameField(
            value = state.accountName,
            onValueChange = actions.onNameChange,
            label = stringResource(R.string.sync_account_name),
            error = error?.takeIf { it.isNameError() }?.let { errorMessage(it) },
            enabled = !stage.busy,
            testTag = TestTags.SYNC_ACCOUNT_NAME,
        )
        SecretField(
            state = passphrase,
            label = stringResource(R.string.sync_passphrase),
            enabled = !stage.busy,
            imeAction = ImeAction.Done,
            onDone = actions.onSignIn,
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        when {
            error == null || error.isNameError() -> Unit
            error.isOutcomeNote() -> NoteCard(text = errorMessage(error), tone = NoteTone.Info, icon = SyncIcons.Help)
            else -> ErrorLine(error)
        }
        if (state.recoveryHint) {
            NoteCard(
                text = stringResource(R.string.sync_sign_in_lost_setup),
                tone = NoteTone.Info,
                icon = SyncIcons.Help,
            )
        }
        if (error is ErrorCode.SyncDeviceLimitReached) {
            NoteCard(
                text = stringResource(R.string.sync_sign_in_device_limit),
                tone = NoteTone.Info,
                icon = SyncIcons.Devices,
            )
        }
        PrimaryButton(
            text = stringResource(R.string.sync_sign_in),
            onClick = actions.onSignIn,
            enabled = state.canSignIn,
            testTag = TestTags.SYNC_SUBMIT,
        )
        TextButton(onClick = actions.onForgot, modifier = Modifier.testTag(TestTags.SYNC_FORGOT)) {
            Text(text = stringResource(R.string.sync_forgot))
        }
        Body(text = stringResource(R.string.sync_sign_in_replace_note))
    }
}

private fun ErrorCode.isOutcomeNote(): Boolean =
    this == ErrorCode.SyncSignInReplacesData || this == ErrorCode.SyncAccountEmpty
