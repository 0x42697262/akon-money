package com.wineff.akonmoney.ui.feature.backup

import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch
import java.text.NumberFormat
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun BackupScreen() {
    val viewModel = routeViewModel<BackupViewModel>(Route.Backup)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val createBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupConstants.BACKUP_MIME_TYPE)) {
            it?.let { uri -> viewModel.createBackup(uri.toString()) }
        }
    val pickBackup =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let { uri -> viewModel.onRestorePicked(uri.toString()) }
        }
    val createCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupConstants.CSV_MIME_TYPE)) {
            it?.let { uri -> viewModel.exportCsv(uri.toString()) }
        }
    val pickCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
            it?.let { uri -> viewModel.importCsv(uri.toString()) }
        }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            scope.launch { snackbarHostState.showSnackbar(messageOf(event, resources)) }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            BackupActions(
                onBack = navigator::back,
                onCreate = { createBackup.launch(viewModel.backupFileName()) },
                onRestore = { pickBackup.launch(arrayOf(BackupConstants.ANY_DOCUMENT)) },
                onConfirmRestore = viewModel::confirmRestore,
                onOpenCsvExport = viewModel::openCsvExport,
                onImportCsv = { pickCsv.launch(arrayOf(BackupConstants.ANY_DOCUMENT)) },
                onDismiss = viewModel::dismiss,
                onToggleColumn = viewModel::toggleColumn,
                onRenameColumn = viewModel::renameColumn,
                onMoveColumn = viewModel::moveColumn,
                onFlag = viewModel::setFlag,
                onExportCsv = { createCsv.launch(viewModel.csvFileName()) },
                onRetry = viewModel::retry,
            )
        }
    BackupContent(state, actions, snackbarHostState)
}

private fun messageOf(event: BackupEvent, resources: Resources): String = when (event) {
    is BackupEvent.BackupCreated -> resources.getString(
        R.string.backup_created,
        formatBytes(event.sizeBytes, resources),
    )

    BackupEvent.Restored -> resources.getString(R.string.backup_restored)

    is BackupEvent.CsvExported -> resources.getString(
        R.string.backup_csv_exported,
        formatBytes(event.sizeBytes, resources),
    )

    is BackupEvent.CsvImported -> importedMessage(event, resources)

    is BackupEvent.Failed -> event.message ?: resources.getString(CoreR.string.error_generic)
}

private fun importedMessage(event: BackupEvent.CsvImported, resources: Resources): String {
    val numbers = NumberFormat.getIntegerInstance(resources.configuration.locales[0])
    val imported =
        resources.getQuantityString(R.plurals.backup_csv_imported, event.count, numbers.format(event.count))
    if (event.createdTags == 0) return imported
    val created = resources.getQuantityString(
        R.plurals.backup_csv_created_tags,
        event.createdTags,
        numbers.format(event.createdTags),
    )
    return resources.getString(R.string.backup_csv_imported_with_tags, imported, created)
}
