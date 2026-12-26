package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.RestoreConfirmDialog
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.DataIcons
import com.wineff.akonmoney.ui.core.icons.SettingsIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.core.util.secondaryItemAlpha
import java.text.NumberFormat
import com.wineff.akonmoney.ui.core.R as CoreR

private val ButtonHeight = 48.dp
private val InfoIconSize = 18.dp
private const val KEY_BUSY = "busy"
private const val KEY_BUTTONS = "buttons"
private const val KEY_INFO = "info"
private const val KEY_CSV_HEADER = "csv_header"
private const val KEY_CSV_EXPORT = "csv_export"
private const val KEY_CSV_IMPORT = "csv_import"
private const val KEY_DB_HEADER = "db_header"
private const val KEY_DB = "db"
private const val KEY_PLAINTEXT = "plaintext"

@Stable
class BackupActions(
    val onBack: () -> Unit = {},
    val onCreate: () -> Unit = {},
    val onRestore: () -> Unit = {},
    val onConfirmRestore: () -> Unit = {},
    val onOpenCsvExport: () -> Unit = {},
    val onImportCsv: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onToggleColumn: (CsvColumnKey) -> Unit = {},
    val onRenameColumn: (CsvColumnKey, String) -> Unit = { _, _ -> },
    val onMoveColumn: (CsvColumnKey, Int) -> Unit = { _, _ -> },
    val onFlag: (CsvColumnKey, CsvFlag, Boolean) -> Unit = { _, _, _ -> },
    val onExportCsv: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onExportAutomatic: (String) -> Unit = {},
    val onDeleteAutomatic: (String) -> Unit = {},
    val onConfirmDeleteAutomatic: () -> Unit = {},
)

@Composable
fun BackupContent(state: BackupState, actions: BackupActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.backup_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        LazyColumn(modifier = Modifier.fillMaxSize().testTag(TestTags.BACKUP_LIST), contentPadding = padding) {
            state.task?.let { task -> item(key = KEY_BUSY) { BusyRow(task) } }
            item(key = KEY_BUTTONS) { BackupButtons(state.busy, actions) }
            item(key = KEY_INFO) { InfoLine(stringResource(R.string.backup_restore_info)) }
            state.sync?.let {
                item(key = KEY_PLAINTEXT) {
                    Box(modifier = Modifier.testTag(TestTags.BACKUP_PLAINTEXT_NOTICE)) {
                        InfoLine(stringResource(R.string.backup_plaintext_notice))
                    }
                }
            }
            item(key = KEY_CSV_HEADER) { PreferenceGroupHeader(stringResource(R.string.backup_csv_header)) }
            item(key = KEY_CSV_EXPORT) {
                TextPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.BACKUP_CSV_EXPORT),
                    title = stringResource(R.string.backup_csv_export),
                    subtitle =
                    state.defaultCsvSize?.let {
                        stringResource(R.string.backup_csv_export_summary_size, formatBytes(it))
                    }
                        ?: stringResource(R.string.backup_csv_export_summary),
                    icon = DataIcons.UploadFile,
                    enabled = !state.busy,
                    onPreferenceClick = actions.onOpenCsvExport,
                )
            }
            item(key = KEY_CSV_IMPORT) {
                TextPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.BACKUP_CSV_IMPORT),
                    title = stringResource(R.string.backup_csv_import),
                    subtitle = stringResource(R.string.backup_csv_import_summary),
                    icon = DataIcons.Download,
                    enabled = !state.busy,
                    onPreferenceClick = actions.onImportCsv,
                )
            }
            databaseItems(state, actions.onRetry)
            state.sync?.let { sync -> automaticItems(sync, state.busy, actions) }
        }
    }
    BackupDialogs(state, actions)
}

@Composable
private fun BackupDialogs(state: BackupState, actions: BackupActions) {
    when (val dialog = state.dialog) {
        is BackupDialog.ConfirmRestore ->
            RestoreConfirmDialog(
                dialog.summary,
                onConfirm = actions.onConfirmRestore,
                onDismiss = actions.onDismiss,
                signedIn = state.sync?.signedIn == true,
            )

        is BackupDialog.CsvExport -> CsvExportDialog(dialog, actions)

        is BackupDialog.DeleteAutomatic -> DeleteAutomaticDialog(dialog.fileName, actions)

        null -> Unit
    }
}

private fun LazyListScope.databaseItems(state: BackupState, onRetry: () -> Unit) {
    item(key = KEY_DB_HEADER) { PreferenceGroupHeader(stringResource(R.string.backup_database_header)) }
    if (state.load == LoadState.Error) item(key = KEY_DB) { DatabaseError(onRetry) }
    state.stats?.let { stats ->
        item(key = KEY_DB) {
            TextPreferenceWidget(
                modifier = Modifier.testTag(TestTags.BACKUP_DATABASE),
                title = databaseLine(stats),
                icon = SettingsIcons.Database,
            )
        }
    }
}

@Composable
private fun DatabaseError(onRetry: () -> Unit) {
    TextPreferenceWidget(
        modifier = Modifier.testTag(TestTags.ERROR_RETRY),
        title = stringResource(CoreR.string.error_load_row),
        icon = AkonIcons.Error,
        onPreferenceClick = onRetry,
    )
}

@Composable
private fun databaseLine(stats: DbStats): String {
    val numbers = NumberFormat.getIntegerInstance(currentLocale())
    val expenses =
        pluralStringResource(
            R.plurals.backup_expense_count,
            stats.expenseCount.toPluralCount(),
            numbers.format(stats.expenseCount),
        )
    val tags =
        pluralStringResource(R.plurals.backup_tag_count, stats.tagCount.toPluralCount(), numbers.format(stats.tagCount))
    return stringResource(
        R.string.backup_database_line,
        expenses,
        tags,
        formatBytes(stats.sizeBytes),
        stats.schemaVersion.toInt(),
    )
}

@Composable
private fun BusyRow(task: BackupTask) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.BACKUP_BUSY),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
        Text(
            text = stringResource(task.label()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private fun BackupTask.label(): Int = when (this) {
    BackupTask.Creating -> R.string.backup_task_creating
    BackupTask.Checking -> R.string.backup_task_checking
    BackupTask.Restoring -> R.string.backup_task_restoring
    BackupTask.Exporting -> R.string.backup_task_exporting
    BackupTask.Importing -> R.string.backup_task_importing
    BackupTask.Deleting -> R.string.backup_task_deleting
}

@Composable
private fun BackupButtons(busy: Boolean, actions: BackupActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        FilledTonalButton(
            onClick = actions.onCreate,
            enabled = !busy,
            modifier = Modifier.weight(1f).heightIn(min = ButtonHeight).testTag(TestTags.BACKUP_CREATE),
            contentPadding = PaddingValues(horizontal = MaterialTheme.padding.small),
        ) {
            ButtonLabel(DataIcons.Backup, stringResource(R.string.backup_create))
        }
        OutlinedButton(
            onClick = actions.onRestore,
            enabled = !busy,
            modifier = Modifier.weight(1f).heightIn(min = ButtonHeight).testTag(TestTags.BACKUP_RESTORE),
            contentPadding = PaddingValues(horizontal = MaterialTheme.padding.small),
        ) {
            ButtonLabel(AkonIcons.Restore, stringResource(R.string.backup_restore))
        }
    }
}

@Composable
private fun ButtonLabel(icon: ImageVector, text: String) {
    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
    Text(text = text, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
}

@Composable
internal fun InfoLine(text: String) {
    Row(
        modifier =
        Modifier
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small)
            .secondaryItemAlpha(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(imageVector = AkonIcons.Info, contentDescription = null, modifier = Modifier.size(InfoIconSize))
        Text(text = text, style = MaterialTheme.typography.bodySmall)
    }
}

internal fun Long.toPluralCount(): Int = coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
