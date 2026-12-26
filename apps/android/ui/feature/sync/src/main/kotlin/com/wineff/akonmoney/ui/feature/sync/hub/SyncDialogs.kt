package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.sync.R
import com.wineff.akonmoney.ui.feature.sync.common.Bullet
import com.wineff.akonmoney.ui.feature.sync.common.PrivacyCards
import com.wineff.akonmoney.ui.feature.sync.common.SecretField
import com.wineff.akonmoney.ui.feature.sync.common.SyncUiConstants

private val SECURE_DIALOG = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)
private val BusySize = 18.dp
private val BusyStroke = 2.dp

@Composable
fun HubDialog(state: SyncHubState, passphrase: TextFieldState, deleteWord: TextFieldState, actions: SyncActions) {
    val busy = state.task != null
    when (val dialog = state.dialog) {
        is SyncDialog.RemoveDevice ->
            PassphraseDialog(
                title = removeTitle(state, dialog.deviceId),
                confirmLabel = stringResource(R.string.sync_remove_confirm),
                passphrase = passphrase,
                state = state,
                actions = actions,
                danger = true,
            ) {
                Text(text = stringResource(R.string.sync_remove_text))
                ReasonPicker(dialog.reason, !busy, actions.onReason)
            }

        SyncDialog.ReplaceKey ->
            PassphraseDialog(
                title = stringResource(R.string.sync_replace_key_title),
                confirmLabel = stringResource(R.string.sync_make_new_key),
                passphrase = passphrase,
                state = state,
                actions = actions,
            ) { Text(text = stringResource(R.string.sync_replace_key_text)) }

        SyncDialog.RotateKeys ->
            PassphraseDialog(
                title = stringResource(R.string.sync_rotate_title),
                confirmLabel = stringResource(R.string.sync_rotate_keys),
                passphrase = passphrase,
                state = state,
                actions = actions,
            ) { RotateBullets(state.rotationOwed) }

        is SyncDialog.SignOut -> SignOutDialog(dialog, state, actions)

        SyncDialog.DeleteAccount ->
            PassphraseDialog(
                title = stringResource(R.string.sync_delete_dialog_title),
                confirmLabel = stringResource(R.string.sync_delete_confirm),
                passphrase = passphrase,
                state = state,
                actions = actions,
                danger = true,
                ready = deleteConfirmed(deleteWord.text),
            ) {
                Text(text = stringResource(R.string.sync_delete_text))
                Text(text = stringResource(R.string.sync_delete_type, SyncUiConstants.DELETE_WORD))
                OutlinedTextField(
                    state = deleteWord,
                    placeholder = { Text(text = SyncUiConstants.DELETE_WORD) },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.SYNC_DELETE_TYPED),
                )
            }

        SyncDialog.Privacy -> PrivacyDialog(actions.onDismissDialog)

        null -> Unit
    }
}

@Composable
private fun PassphraseDialog(
    title: String,
    confirmLabel: String,
    passphrase: TextFieldState,
    state: SyncHubState,
    actions: SyncActions,
    danger: Boolean = false,
    ready: Boolean = true,
    body: @Composable ColumnScope.() -> Unit,
) {
    val busy = state.task != null
    AlertDialog(
        onDismissRequest = actions.onDismissDialog,
        properties = SECURE_DIALOG,
        modifier = Modifier.testTag(TestTags.SYNC_DIALOG),
        title = { Text(text = title) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                body()
                if (state.task == HubTask.RotatingKeys) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(text = stringResource(R.string.sync_rotating), style = MaterialTheme.typography.bodySmall)
                }
                SecretField(
                    state = passphrase,
                    label = stringResource(R.string.sync_passphrase),
                    error = state.dialogError?.let { dialogError(it) },
                    enabled = !busy,
                    imeAction = ImeAction.Done,
                    testTag = TestTags.SYNC_DIALOG_PASSPHRASE,
                )
            }
        },
        confirmButton = {
            ConfirmButton(
                confirmLabel,
                ready && !busy && passphrase.text.isNotEmpty(),
                busy,
                danger,
                actions.onConfirmDialog,
            )
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDialog, enabled = !busy) {
                Text(text = stringResource(R.string.sync_cancel))
            }
        },
    )
}

@Composable
private fun ConfirmButton(label: String, enabled: Boolean, busy: Boolean, danger: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, modifier = Modifier.testTag(TestTags.SYNC_DIALOG_CONFIRM)) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.padding(end = MaterialTheme.padding.small).size(BusySize),
                strokeWidth = BusyStroke,
            )
        }
        Text(
            text = label,
            color = if (danger && enabled) MaterialTheme.colorScheme.error else Color.Unspecified,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
private fun ReasonPicker(reason: RemoveReason, enabled: Boolean, onReason: (RemoveReason) -> Unit) {
    Column(modifier = Modifier.selectableGroup()) {
        RemoveReason.entries.forEach { option ->
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .selectable(selected = option == reason, enabled = enabled, role = Role.RadioButton) {
                        onReason(option)
                    }
                    .padding(vertical = MaterialTheme.padding.extraSmall)
                    .testTag(TestTags.SYNC_REASON_PREFIX + option.name.lowercase()),
                verticalAlignment = Alignment.Top,
            ) {
                RadioButton(selected = option == reason, onClick = null, enabled = enabled)
                Column(modifier = Modifier.padding(start = MaterialTheme.padding.small)) {
                    Text(text = stringResource(reasonTitle(option)), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        text = stringResource(reasonDetail(option)),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

private fun reasonTitle(reason: RemoveReason): Int = when (reason) {
    RemoveReason.NoLongerUsed -> R.string.sync_reason_unused
    RemoveReason.LostOrStolen -> R.string.sync_reason_lost
}

private fun reasonDetail(reason: RemoveReason): Int = when (reason) {
    RemoveReason.NoLongerUsed -> R.string.sync_reason_unused_detail
    RemoveReason.LostOrStolen -> R.string.sync_reason_lost_detail
}

@Composable
private fun RotateBullets(owed: Boolean) {
    if (owed) {
        Text(text = stringResource(R.string.sync_rotate_owed), color = MaterialTheme.colorScheme.error)
    }
    Bullet(icon = SyncIcons.Key, text = stringResource(R.string.sync_rotate_new_keys))
    Bullet(icon = SyncIcons.CloudUpload, text = stringResource(R.string.sync_rotate_upload))
    Bullet(icon = SyncIcons.Devices, text = stringResource(R.string.sync_rotate_others))
}

@Composable
private fun SignOutDialog(dialog: SyncDialog.SignOut, state: SyncHubState, actions: SyncActions) {
    val busy = state.task != null
    val unpushed = state.status?.unpushed ?: 0
    AlertDialog(
        onDismissRequest = actions.onDismissDialog,
        modifier = Modifier.testTag(TestTags.SYNC_DIALOG),
        title = { Text(text = stringResource(R.string.sync_sign_out_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.sync_sign_out_text))
                state.dialogError?.let { Text(text = errorMessage(it), color = MaterialTheme.colorScheme.error) }
                if (dialog.discard && unpushed > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.sync_sign_out_unpushed, unpushed.toCount(), unpushed),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            ConfirmButton(stringResource(R.string.sync_sign_out), !busy, busy, dialog.discard, actions.onConfirmDialog)
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissDialog, enabled = !busy) {
                Text(text = stringResource(R.string.sync_cancel))
            }
        },
    )
}

@Composable
private fun PrivacyDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TestTags.SYNC_DIALOG),
        title = { Text(text = stringResource(R.string.sync_privacy_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                PrivacyCards()
                Text(text = stringResource(R.string.sync_privacy_text))
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.sync_done)) } },
    )
}

internal fun Long.toCount(): Int = coerceIn(0, Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun dialogError(code: ErrorCode): String = when (code) {
    ErrorCode.SyncLoginFailed -> stringResource(R.string.sync_dialog_passphrase_wrong)
    else -> errorMessage(code)
}

@Composable
private fun removeTitle(state: SyncHubState, deviceId: String): String {
    val row = (state.devices as? DevicesUi.Loaded)?.rows?.firstOrNull { it.id == deviceId }
        ?: return stringResource(R.string.sync_remove_title)
    return stringResource(
        R.string.sync_remove_named_title,
        DateFormats.format(row.added, DateSkeleton.DayYear, currentLocale()),
    )
}
