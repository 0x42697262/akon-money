package com.wineff.akonmoney.ui.feature.sync.recover

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.KeyboardActionHandler
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.allCaps
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.BecomeAccountDataDialog
import com.wineff.akonmoney.ui.feature.sync.common.Body
import com.wineff.akonmoney.ui.feature.sync.common.Bullet
import com.wineff.akonmoney.ui.feature.sync.common.ErrorLine
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncPage
import com.wineff.akonmoney.ui.feature.sync.common.Headline
import com.wineff.akonmoney.ui.feature.sync.common.Hero
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyGroupBreaks
import com.wineff.akonmoney.ui.feature.sync.common.KeyInputLocale
import com.wineff.akonmoney.ui.feature.sync.common.KeyLostPage
import com.wineff.akonmoney.ui.feature.sync.common.KeyPage
import com.wineff.akonmoney.ui.feature.sync.common.NameField
import com.wineff.akonmoney.ui.feature.sync.common.NoteCard
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeterView
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.ReplaceDataDialog
import com.wineff.akonmoney.ui.feature.sync.common.SecondaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SecureWindow
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage
import com.wineff.akonmoney.ui.feature.sync.common.isPassphraseError
import com.wineff.akonmoney.ui.feature.sync.common.shakeOn
import com.wineff.akonmoney.ui.feature.sync.common.stageTransition

@Stable
class RecoverFields(
    val recoveryKey: TextFieldState,
    val newPassphrase: TextFieldState,
    val confirmation: TextFieldState,
    val lastGroup: TextFieldState,
)

@Stable
class RecoverActions(
    val onBack: () -> Unit = {},
    val onNameChange: (String) -> Unit = {},
    val onCheckKey: () -> Unit = {},
    val onBackToKey: () -> Unit = {},
    val onRecover: () -> Unit = {},
    val onConfirmReplace: () -> Unit = {},
    val onConfirmBecome: () -> Unit = {},
    val onDismissDialog: () -> Unit = {},
    val onChoose: (AfterRecoveryChoice) -> Unit = {},
    val onKeepKey: () -> Unit = {},
    val onRetrySync: () -> Unit = {},
    val onFinish: () -> Unit = {},
    val key: KeyActions = KeyActions(),
)

@Composable
fun RecoverContent(
    state: RecoverState,
    fields: RecoverFields,
    serverAddress: String?,
    actions: RecoverActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    val key = state.key
    AnimatedContent(
        targetState = state.stage,
        contentKey = { it::class },
        transitionSpec = stageTransition(),
    ) { stage ->
        when (stage) {
            is RecoverStage.EnterKey -> EnterKey(state, stage, fields, actions, snackbarHostState)

            is RecoverStage.NewPassphrase -> NewPassphrase(state, stage, fields, actions)

            RecoverStage.Working ->
                FirstSyncPage(FirstSync.Running(FirstSyncDirection.Download, Arrival.Recovered(null)), {}, {})

            is RecoverStage.AfterRecovery -> AfterRecovery(stage, fields.newPassphrase, actions)

            RecoverStage.Key ->
                if (key !=
                    null
                ) {
                    KeyPage(key, fields.lastGroup, state.accountName, serverAddress, actions.key, snackbarHostState)
                }

            is RecoverStage.Syncing -> FirstSyncPage(stage.sync, actions.onRetrySync, actions.onFinish)
        }
    }
    when (state.dialog) {
        RecoverDialog.ReplaceData -> ReplaceDataDialog(actions.onConfirmReplace, actions.onDismissDialog)
        RecoverDialog.BecomeAccountData -> BecomeAccountDataDialog(actions.onConfirmBecome, actions.onDismissDialog)
        null -> Unit
    }
}

@Composable
private fun EnterKey(
    state: RecoverState,
    stage: RecoverStage.EnterKey,
    fields: RecoverFields,
    actions: RecoverActions,
    snackbarHostState: SnackbarHostState?,
) {
    SecureWindow()
    BackHandler(enabled = stage.busy) {}
    SyncPage(
        title = stringResource(R.string.sync_recover_title),
        onBack = actions.onBack.takeUnless { stage.busy },
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_RECOVER,
    ) {
        Body(text = stringResource(R.string.sync_recover_intro))
        NameField(
            value = state.accountName,
            onValueChange = actions.onNameChange,
            label = stringResource(R.string.sync_account_name),
            enabled = !stage.busy,
            testTag = TestTags.SYNC_ACCOUNT_NAME,
        )
        OutlinedTextField(
            state = fields.recoveryKey,
            modifier = Modifier.fillMaxWidth().shakeOn(stage.error).testTag(TestTags.SYNC_RECOVERY_KEY_INPUT),
            enabled = !stage.busy,
            label = { Text(text = stringResource(R.string.sync_recovery_key)) },
            placeholder = { Text(text = stringResource(R.string.sync_recovery_key_placeholder)) },
            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
            isError = stage.error != null,
            supportingText = {
                Text(text = stage.error?.let { errorMessage(it) } ?: stringResource(R.string.sync_recovery_key_check))
            },
            outputTransformation = KeyGroupBreaks,
            inputTransformation = InputTransformation.allCaps(KeyInputLocale),
            keyboardOptions =
            KeyboardOptions(
                autoCorrectEnabled = false,
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            onKeyboardAction = KeyboardActionHandler { actions.onCheckKey() },
        )
        PrimaryButton(
            text = stringResource(R.string.sync_continue),
            onClick = actions.onCheckKey,
            enabled = state.canContinue,
            busy = stage.busy,
            testTag = TestTags.SYNC_SUBMIT,
        )
        NoteCard(text = stringResource(R.string.sync_recover_no_key), tone = NoteTone.Info, icon = AkonIcons.Info)
    }
}

@Composable
private fun NewPassphrase(
    state: RecoverState,
    stage: RecoverStage.NewPassphrase,
    fields: RecoverFields,
    actions: RecoverActions,
) {
    SecureWindow()
    BackHandler(onBack = actions.onBackToKey)
    val error = stage.error
    SyncPage(
        title = stringResource(R.string.sync_new_passphrase_title),
        onBack = actions.onBackToKey,
        listTag = TestTags.SYNC_RECOVER,
    ) {
        NoteCard(
            title = stringResource(R.string.sync_recover_accepted_title),
            text = stringResource(R.string.sync_recover_accepted),
            tone = NoteTone.Good,
            icon = SyncIcons.CheckCircle,
        )
        SecretField(
            state = fields.newPassphrase,
            label = stringResource(R.string.sync_new_passphrase),
            error = error?.takeIf { it.isPassphraseError() }?.let { errorMessage(it) },
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        PassphraseMeterView(state.meter)
        SecretField(
            state = fields.confirmation,
            label = stringResource(R.string.sync_passphrase_confirm),
            error = if (state.mismatch) stringResource(R.string.sync_passphrase_mismatch) else null,
            imeAction = ImeAction.Done,
            onDone = actions.onRecover,
            testTag = TestTags.SYNC_PASSPHRASE_CONFIRM,
        )
        Body(text = stringResource(R.string.sync_recover_signs_out))
        if (error != null && !error.isPassphraseError()) ErrorLine(error)
        PrimaryButton(
            text = stringResource(R.string.sync_save_passphrase),
            onClick = actions.onRecover,
            enabled = state.canRecover,
            testTag = TestTags.SYNC_SUBMIT,
        )
    }
}

@Composable
private fun AfterRecovery(stage: RecoverStage.AfterRecovery, passphrase: TextFieldState, actions: RecoverActions) {
    if (stage.keyLost) {
        KeyLostPage(
            passphrase = passphrase,
            busy = stage.busy,
            error = stage.error,
            onMakeKey = { actions.onChoose(AfterRecoveryChoice.NewRecoveryKey) },
            onLater = actions.onFinish,
        )
        return
    }
    SecureWindow()
    BackHandler(enabled = stage.busy) {}
    SyncPage(
        title = stringResource(R.string.sync_after_recovery_title),
        onBack = null,
        listTag = TestTags.SYNC_AFTER_RECOVERY,
    ) {
        Hero(icon = SyncIcons.Key, tone = NoteTone.Warning)
        Headline(text = stringResource(R.string.sync_after_recovery_headline))
        Body(text = stringResource(R.string.sync_after_recovery_body), center = true)
        Bullet(icon = SyncIcons.LockReset, text = stringResource(R.string.sync_after_recovery_rotate_note))
        Bullet(icon = SyncIcons.Key, text = stringResource(R.string.sync_after_recovery_key_note))
        if (stage.needsPassphrase) {
            SecretField(
                state = passphrase,
                label = stringResource(R.string.sync_new_passphrase),
                enabled = !stage.busy,
                testTag = TestTags.SYNC_PASSPHRASE,
            )
        }
        ErrorLine(stage.error)
        PrimaryButton(
            text = stringResource(R.string.sync_rotate_keys),
            onClick = { actions.onChoose(AfterRecoveryChoice.RotateKeys) },
            busy = stage.busy,
            testTag = TestTags.SYNC_ROTATE,
        )
        SecondaryButton(
            text = stringResource(R.string.sync_make_new_key),
            onClick = { actions.onChoose(AfterRecoveryChoice.NewRecoveryKey) },
            enabled = !stage.busy,
            testTag = TestTags.SYNC_NEW_KEY,
        )
        SecondaryButton(
            text = stringResource(R.string.sync_keep_key),
            onClick = actions.onKeepKey,
            enabled = !stage.busy,
            testTag = TestTags.SYNC_KEEP_KEY,
        )
    }
}
