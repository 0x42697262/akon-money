package com.wineff.akonmoney.ui.feature.sync.common

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.sync.R

@Composable
fun KeyLostPage(
    passphrase: TextFieldState,
    busy: Boolean,
    error: ErrorCode?,
    onMakeKey: () -> Unit,
    onLater: () -> Unit,
) {
    SecureWindow()
    BackHandler(enabled = busy) {}
    SyncPage(
        title = stringResource(R.string.sync_key_lost_title),
        onBack = onLater.takeUnless { busy },
        listTag = TestTags.SYNC_KEY_LOST,
    ) {
        Hero(icon = SyncIcons.Key, tone = NoteTone.Warning)
        Headline(text = stringResource(R.string.sync_key_lost_headline))
        Body(text = stringResource(R.string.sync_key_lost_body), center = true)
        SecretField(
            state = passphrase,
            label = stringResource(R.string.sync_passphrase),
            error = error?.let { errorMessage(it) },
            enabled = !busy,
            imeAction = ImeAction.Done,
            onDone = onMakeKey,
            testTag = TestTags.SYNC_PASSPHRASE,
        )
        PrimaryButton(
            text = stringResource(R.string.sync_make_new_key),
            onClick = onMakeKey,
            busy = busy,
            testTag = TestTags.SYNC_NEW_KEY,
        )
        SecondaryButton(text = stringResource(R.string.sync_later), onClick = onLater, enabled = !busy)
    }
}

@Composable
fun ReplaceDataDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TestTags.SYNC_REPLACE_DIALOG),
        title = { Text(text = stringResource(R.string.sync_replace_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.sync_replace_text))
                Text(text = stringResource(R.string.sync_replace_backup))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestTags.SYNC_DIALOG_CONFIRM)) {
                Text(text = stringResource(R.string.sync_replace_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.sync_cancel)) } },
    )
}

@Composable
fun BecomeAccountDataDialog(onConfirm: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TestTags.SYNC_EMPTY_ACCOUNT_DIALOG),
        title = { Text(text = stringResource(R.string.sync_empty_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.sync_empty_text))
                Text(text = stringResource(R.string.sync_empty_most_data))
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestTags.SYNC_DIALOG_CONFIRM)) {
                Text(text = stringResource(R.string.sync_empty_confirm))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.sync_cancel)) } },
    )
}
