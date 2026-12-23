package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.icons.DataIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
internal fun CsvExportDialog(dialog: BackupDialog.CsvExport, actions: BackupActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag(TestTags.CSV_DIALOG),
        title = { Text(text = stringResource(R.string.csv_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.csv_subtitle), style = MaterialTheme.typography.bodySmall)
                Text(text = stringResource(R.string.csv_rate_columns_hint), style = MaterialTheme.typography.bodySmall)
                LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
                    itemsIndexed(dialog.columns, key = { _, column -> column.key.name }) { index, column ->
                        CsvColumnRow(column, first = index == 0, last = index == dialog.columns.lastIndex, actions)
                        if (index < dialog.columns.lastIndex) HorizontalDivider()
                    }
                }
                SizeFooter(dialog)
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onExportCsv,
                enabled = dialog.canExport,
                modifier = Modifier.testTag(TestTags.CSV_EXPORT_CONFIRM),
            ) {
                Text(text = stringResource(R.string.csv_export))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
private fun CsvColumnRow(column: CsvColumnDraft, first: Boolean, last: Boolean, actions: BackupActions) {
    val id = column.key.name
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = MaterialTheme.padding.extraSmall).testTag(
            TestTags.CSV_COLUMN_PREFIX + id,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(
                checked = column.enabled,
                onCheckedChange = { actions.onToggleColumn(column.key) },
                modifier = Modifier.testTag(TestTags.CSV_ENABLE_PREFIX + id),
            )
            OutlinedTextField(
                value = column.column.header,
                onValueChange = { actions.onRenameColumn(column.key, it) },
                modifier = Modifier.weight(1f).testTag(TestTags.CSV_HEADER_PREFIX + id),
                enabled = column.enabled,
                singleLine = true,
                label = { Text(text = column.defaultHeader) },
            )
            Column {
                IconButton(
                    onClick = { actions.onMoveColumn(column.key, BackupConstants.MOVE_UP) },
                    enabled = !first,
                    modifier = Modifier.testTag(TestTags.CSV_UP_PREFIX + id),
                ) {
                    Icon(DataIcons.ArrowUpward, contentDescription = stringResource(R.string.csv_move_up))
                }
                IconButton(
                    onClick = { actions.onMoveColumn(column.key, BackupConstants.MOVE_DOWN) },
                    enabled = !last,
                    modifier = Modifier.testTag(TestTags.CSV_DOWN_PREFIX + id),
                ) {
                    Icon(DataIcons.ArrowDownward, contentDescription = stringResource(R.string.csv_move_down))
                }
            }
        }
        column.flag?.let { flag -> FlagRow(column, flag, actions) }
    }
}

@Composable
private fun FlagRow(column: CsvColumnDraft, flag: CsvFlag, actions: BackupActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = MaterialTheme.padding.extraLarge),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = stringResource(flag.label()),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Switch(
            checked = column.flagValue(flag),
            onCheckedChange = { actions.onFlag(column.key, flag, it) },
            enabled = column.enabled,
            modifier = Modifier.testTag(TestTags.CSV_FLAG_PREFIX + column.key.name),
        )
    }
}

private fun CsvFlag.label(): Int = when (this) {
    CsvFlag.TagsAsIds -> R.string.csv_flag_tags_as_ids
    CsvFlag.AmountMinorDivided -> R.string.csv_flag_amount_divided
    CsvFlag.SpentAtDateOnly -> R.string.csv_flag_date_only
}

@Composable
private fun SizeFooter(dialog: BackupDialog.CsvExport) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.csv_size_label), style = MaterialTheme.typography.titleSmall)
            Text(
                text = pluralStringResource(R.plurals.csv_selected, dialog.selectedCount, dialog.selectedCount),
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Text(
            text =
            when (val size = dialog.size) {
                is CsvSize.Known -> formatBytes(size.bytes)
                CsvSize.Loading -> stringResource(R.string.csv_size_loading)
                CsvSize.Unavailable -> stringResource(R.string.csv_size_unavailable)
            },
            modifier = Modifier.testTag(TestTags.CSV_SIZE),
            style = MaterialTheme.typography.titleSmall,
        )
    }
}
