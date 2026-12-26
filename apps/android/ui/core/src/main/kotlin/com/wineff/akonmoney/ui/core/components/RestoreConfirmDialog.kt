package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.text.NumberFormat

@Composable
fun RestoreConfirmDialog(
    summary: BackupSummary,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    signedIn: Boolean = false,
) {
    val numbers = NumberFormat.getIntegerInstance(currentLocale())
    val expenses =
        pluralStringResource(
            R.plurals.restore_expense_count,
            summary.expenseCount.toPluralCount(),
            numbers.format(summary.expenseCount),
        )
    val tags =
        pluralStringResource(
            R.plurals.restore_tag_count,
            summary.tagCount.toPluralCount(),
            numbers.format(summary.tagCount),
        )
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag(TestTags.RESTORE_DIALOG),
        title = { Text(text = stringResource(R.string.restore_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.restore_counts, expenses, tags, summary.schemaVersion.toInt()))
                Text(text = stringResource(R.string.restore_text))
                if (signedIn) SignedInWarning(summary.schemaVersion)
            }
        },
        confirmButton = {
            TextButton(onClick = onConfirm, modifier = Modifier.testTag(TestTags.RESTORE_CONFIRM)) {
                Text(text = stringResource(R.string.restore_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(R.string.action_cancel)) }
        },
    )
}

private fun Long.toPluralCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

@Composable
private fun SignedInWarning(schemaVersion: Long) {
    Text(
        text = stringResource(R.string.restore_signed_in),
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag(TestTags.RESTORE_SYNC_WARNING),
    )
    when {
        schemaVersion < SETTINGS_SCHEMA -> Text(text = stringResource(R.string.restore_signed_in_settings_and_rates))
        schemaVersion < RATES_SCHEMA -> Text(text = stringResource(R.string.restore_signed_in_rates))
    }
}

private const val SETTINGS_SCHEMA = 6L
private const val RATES_SCHEMA = 7L
