package com.wineff.akonmoney.ui.feature.sync.reset

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.allCaps
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Body
import com.wineff.akonmoney.ui.feature.sync.common.ErrorLine
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyGroupBreaks
import com.wineff.akonmoney.ui.feature.sync.common.KeyInputLocale
import com.wineff.akonmoney.ui.feature.sync.common.KeyPage
import com.wineff.akonmoney.ui.feature.sync.common.NoteCard
import com.wineff.akonmoney.ui.feature.sync.common.NoteTone
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeterView
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SecureWindow
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage
import com.wineff.akonmoney.ui.feature.sync.common.isPassphraseError
import com.wineff.akonmoney.ui.feature.sync.common.stageTransition

@Stable
class ResetFields(
    val credential: TextFieldState,
    val passphrase: TextFieldState,
    val confirmation: TextFieldState,
    val lastGroup: TextFieldState,
)

@Stable
class ResetActions(
    val onBack: () -> Unit = {},
    val onMethod: (ResetMethod) -> Unit = {},
    val onReset: () -> Unit = {},
    val onKeep: () -> Unit = {},
    val onDismissKeep: () -> Unit = {},
    val key: KeyActions = KeyActions(),
)

@Composable
fun ResetServerContent(
    state: ResetState,
    fields: ResetFields,
    accountName: String?,
    serverAddress: String?,
    actions: ResetActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    val key = state.key
    AnimatedContent(
        targetState = state.stage,
        contentKey = { it::class },
        transitionSpec = stageTransition(),
    ) { stage ->
        when (stage) {
            is ResetStage.Form -> ResetForm(state, stage, fields, actions, snackbarHostState)

            ResetStage.Key ->
                if (key !=
                    null
                ) {
                    KeyPage(key, fields.lastGroup, accountName, serverAddress, actions.key, snackbarHostState)
                }
        }
    }
    if (state.confirmKeep) KeepDialog(actions)
}

@Composable
private fun ResetForm(
    state: ResetState,
    stage: ResetStage.Form,
    fields: ResetFields,
    actions: ResetActions,
    snackbarHostState: SnackbarHostState?,
) {
    SecureWindow()
    BackHandler(enabled = stage.busy) {}
    val error = stage.error
    SyncPage(
        title = stringResource(R.string.sync_reset_title),
        onBack = actions.onBack.takeUnless { stage.busy },
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_RESET,
    ) {
        NoteCard(
            title = stringResource(R.string.sync_rollback_title),
            text = stringResource(R.string.sync_rollback_explained),
            tone = NoteTone.Danger,
            icon = SyncIcons.SyncProblem,
        )
        Body(text = stringResource(R.string.sync_reset_intro))
        MethodPicker(state.method, !stage.busy, actions.onMethod)
        CredentialField(state.method, fields.credential, !stage.busy, error)
        SecretField(
            state = fields.passphrase,
            label = stringResource(R.string.sync_new_passphrase),
            error = error?.takeIf { it.isPassphraseError() }?.let { errorMessage(it) },
            enabled = !stage.busy,
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        PassphraseMeterView(state.meter)
        SecretField(
            state = fields.confirmation,
            label = stringResource(R.string.sync_passphrase_confirm),
            error = if (state.mismatch) stringResource(R.string.sync_passphrase_mismatch) else null,
            enabled = !stage.busy,
            imeAction = ImeAction.Done,
            onDone = actions.onReset,
            testTag = TestTags.SYNC_PASSPHRASE_CONFIRM,
        )
        NoteCard(text = stringResource(R.string.sync_reset_old_passphrase_warning), tone = NoteTone.Warning)
        if (error != null && !error.isPassphraseError() && !error.isCredentialError()) ErrorLine(error)
        PrimaryButton(
            text = stringResource(R.string.sync_reset_confirm),
            onClick = actions.onReset,
            enabled = state.canReset,
            busy = stage.busy,
            busyText = stringResource(R.string.sync_resetting),
            testTag = TestTags.SYNC_SUBMIT,
        )
    }
}

@Composable
private fun MethodPicker(method: ResetMethod, enabled: Boolean, onMethod: (ResetMethod) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        ResetMethod.entries.forEachIndexed { index, option ->
            SegmentedButton(
                selected = method == option,
                onClick = { onMethod(option) },
                enabled = enabled,
                shape = SegmentedButtonDefaults.itemShape(index, ResetMethod.entries.size),
                icon = {},
                modifier = Modifier.fillMaxHeight().testTag(
                    TestTags.SYNC_RESET_METHOD_PREFIX + option.name.lowercase(),
                ),
            ) {
                Text(
                    text =
                    stringResource(
                        when (option) {
                            ResetMethod.Passphrase -> R.string.sync_reset_with_passphrase
                            ResetMethod.RecoveryKey -> R.string.sync_reset_with_key
                        },
                    ),
                )
            }
        }
    }
}

@Composable
private fun CredentialField(method: ResetMethod, credential: TextFieldState, enabled: Boolean, error: ErrorCode?) {
    val message = error?.takeIf { it.isCredentialError() }?.let { errorMessage(it) }
    when (method) {
        ResetMethod.Passphrase ->
            SecretField(
                state = credential,
                label = stringResource(R.string.sync_reset_current_passphrase),
                error = message,
                enabled = enabled,
                testTag = TestTags.SYNC_CURRENT_PASSPHRASE,
            )

        ResetMethod.RecoveryKey ->
            OutlinedTextField(
                state = credential,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.SYNC_RECOVERY_KEY_INPUT),
                enabled = enabled,
                label = { Text(text = stringResource(R.string.sync_recovery_key)) },
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                isError = message != null,
                supportingText = message?.let { { Text(text = it) } },
                outputTransformation = KeyGroupBreaks,
                inputTransformation = InputTransformation.allCaps(KeyInputLocale),
                keyboardOptions =
                KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Password,
                    imeAction = ImeAction.Next,
                ),
            )
    }
}

private fun ErrorCode.isCredentialError(): Boolean = this == ErrorCode.SyncLoginFailed ||
    this == ErrorCode.SyncRecoveryFailed ||
    this == ErrorCode.SyncRecoveryKeyTypo

@Composable
private fun KeepDialog(actions: ResetActions) {
    AlertDialog(
        onDismissRequest = actions.onDismissKeep,
        modifier = Modifier.testTag(TestTags.SYNC_KEEP_DIALOG),
        title = { Text(text = stringResource(R.string.sync_reset_keep_title)) },
        text = { Text(text = stringResource(R.string.sync_reset_keep_text)) },
        confirmButton = {
            TextButton(onClick = actions.onKeep, modifier = Modifier.testTag(TestTags.SYNC_DIALOG_CONFIRM)) {
                Text(text = stringResource(R.string.sync_reset_keep_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissKeep) { Text(text = stringResource(R.string.sync_reset_keep_change)) }
        },
    )
}
