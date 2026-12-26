package com.wineff.akonmoney.ui.feature.sync.passphrase

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Body
import com.wineff.akonmoney.ui.feature.sync.common.ErrorLine
import com.wineff.akonmoney.ui.feature.sync.common.PassphraseMeterView
import com.wineff.akonmoney.ui.feature.sync.common.PrimaryButton
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SecureWindow
import com.wineff.akonmoney.ui.feature.sync.common.SyncPage

@Stable
class ChangePassphraseFields(
    val current: TextFieldState,
    val passphrase: TextFieldState,
    val confirmation: TextFieldState,
)

@Stable
class ChangePassphraseActions(
    val onBack: () -> Unit = {},
    val onSignOutOthers: (Boolean) -> Unit = {},
    val onSave: () -> Unit = {},
)

@Composable
fun ChangePassphraseContent(
    state: ChangePassphraseState,
    fields: ChangePassphraseFields,
    actions: ChangePassphraseActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    SecureWindow()
    BackHandler(enabled = state.busy) {}
    SyncPage(
        title = stringResource(R.string.sync_change_title),
        onBack = actions.onBack.takeUnless { state.busy },
        snackbarHost = snackbarHostState?.let { host -> { SnackbarHost(host) } },
        listTag = TestTags.SYNC_CHANGE_PASSPHRASE,
    ) {
        SecretField(
            state = fields.current,
            label = stringResource(R.string.sync_current_passphrase),
            error = state.error?.takeIf { state.errorField == PassphraseField.Current }?.let { currentError(it) },
            enabled = !state.busy,
            testTag = TestTags.SYNC_CURRENT_PASSPHRASE,
        )
        SecretField(
            state = fields.passphrase,
            label = stringResource(R.string.sync_new_passphrase),
            error = state.error?.takeIf { state.errorField == PassphraseField.New }?.let { errorMessage(it) },
            enabled = !state.busy,
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        PassphraseMeterView(state.meter)
        SecretField(
            state = fields.confirmation,
            label = stringResource(R.string.sync_passphrase_confirm),
            error = if (state.mismatch) stringResource(R.string.sync_passphrase_mismatch) else null,
            enabled = !state.busy,
            imeAction = ImeAction.Done,
            onDone = actions.onSave,
            testTag = TestTags.SYNC_PASSPHRASE_CONFIRM,
        )
        SignOutOthersRow(state.signOutOthers, !state.busy, actions.onSignOutOthers)
        Body(text = stringResource(R.string.sync_change_note))
        if (state.errorField == null) ErrorLine(state.error)
        PrimaryButton(
            text = stringResource(R.string.sync_change_save),
            onClick = actions.onSave,
            enabled = state.canSave,
            busy = state.busy,
            testTag = TestTags.SYNC_SUBMIT,
        )
    }
}

@Composable
private fun SignOutOthersRow(checked: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Checkbox,
                onValueChange = onChange,
            ).testTag(TestTags.SYNC_SIGN_OUT_OTHERS),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Column(
            modifier = Modifier.weight(1f).padding(start = MaterialTheme.padding.small),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        ) {
            Text(text = stringResource(R.string.sync_sign_out_others), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = stringResource(R.string.sync_sign_out_others_detail),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun currentError(code: ErrorCode): String = when (code) {
    ErrorCode.SyncLoginFailed -> stringResource(R.string.sync_current_passphrase_wrong)
    else -> errorMessage(code)
}
