package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.AutomaticBackupKind
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.breakableFileName
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.DataIcons
import com.wineff.akonmoney.ui.core.icons.SyncIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.R as CoreR

private const val KEY_AUTOMATIC_HEADER = "automatic_header"
private const val KEY_AUTOMATIC_TOTAL = "automatic_total"
private const val KEY_AUTOMATIC_PREFIX = "automatic_"

internal fun LazyListScope.automaticItems(sync: BackupSync, busy: Boolean, actions: BackupActions) {
    item(key = KEY_AUTOMATIC_HEADER) { PreferenceGroupHeader(stringResource(R.string.backup_automatic_header)) }
    item(key = KEY_AUTOMATIC_TOTAL) {
        InfoLine(
            if (sync.backups.isEmpty()) {
                stringResource(R.string.backup_automatic_none)
            } else {
                stringResource(R.string.backup_automatic_total, formatBytes(sync.totalBytes))
            },
        )
    }
    items(sync.backups, key = { KEY_AUTOMATIC_PREFIX + it.fileName }) { backup ->
        AutomaticRow(backup, busy, actions, Modifier.animateItem())
    }
}

@Composable
private fun AutomaticRow(backup: AutomaticBackup, busy: Boolean, actions: BackupActions, modifier: Modifier) {
    TextPreferenceWidget(
        modifier = modifier.testTag(TestTags.BACKUP_AUTOMATIC_PREFIX + backup.fileName),
        title = breakableFileName(backup.fileName),
        subtitle = stringResource(kindLabel(backup.kind), formatBytes(backup.bytes)),
        icon = SyncIcons.Backup,
        widget = {
            Row {
                IconButton(
                    onClick = { actions.onExportAutomatic(backup.fileName) },
                    enabled = !busy,
                    modifier = Modifier.testTag(TestTags.BACKUP_AUTOMATIC_EXPORT_PREFIX + backup.fileName),
                ) {
                    Icon(
                        imageVector = DataIcons.UploadFile,
                        contentDescription = stringResource(R.string.backup_automatic_export),
                    )
                }
                IconButton(
                    onClick = { actions.onDeleteAutomatic(backup.fileName) },
                    enabled = !busy,
                    modifier = Modifier.testTag(TestTags.BACKUP_AUTOMATIC_DELETE_PREFIX + backup.fileName),
                ) {
                    Icon(
                        imageVector = AkonIcons.Delete,
                        contentDescription = stringResource(R.string.backup_automatic_delete),
                    )
                }
            }
        },
    )
}

private fun kindLabel(kind: AutomaticBackupKind): Int = when (kind) {
    AutomaticBackupKind.BeforeSignIn -> R.string.backup_automatic_before_sign_in
    AutomaticBackupKind.BeforeRejoin -> R.string.backup_automatic_before_rejoin
    AutomaticBackupKind.BeforeSignUp -> R.string.backup_automatic_before_sign_up
}

@Composable
internal fun DeleteAutomaticDialog(fileName: String, actions: BackupActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(text = stringResource(R.string.backup_automatic_delete_title)) },
        text = { Text(text = stringResource(R.string.backup_automatic_delete_text, breakableFileName(fileName))) },
        confirmButton = {
            TextButton(onClick = actions.onConfirmDeleteAutomatic) {
                Text(text = stringResource(R.string.backup_automatic_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
