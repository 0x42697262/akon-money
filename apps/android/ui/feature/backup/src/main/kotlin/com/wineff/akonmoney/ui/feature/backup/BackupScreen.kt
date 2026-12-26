package com.wineff.akonmoney.ui.feature.backup

import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import kotlinx.coroutines.launch
import java.text.NumberFormat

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
    val exportAutomatic = rememberAutomaticExport(viewModel::exportAutomatic)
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
                onExportAutomatic = exportAutomatic,
                onDeleteAutomatic = viewModel::askDeleteAutomatic,
                onConfirmDeleteAutomatic = viewModel::confirmDeleteAutomatic,
            )
        }
    BackupContent(state, actions, snackbarHostState)
}

@Composable
private fun rememberAutomaticExport(export: (String, String) -> Unit): (String) -> Unit {
    var exporting by rememberSaveable { mutableStateOf<String?>(null) }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupConstants.BACKUP_MIME_TYPE)) {
            val name = exporting
            exporting = null
            if (it != null && name != null) export(name, it.toString())
        }
    return remember(launcher) {
        { name ->
            exporting = name
            launcher.launch(name)
        }
    }
}

internal fun messageOf(event: BackupEvent, resources: Resources): String = when (event) {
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

    is BackupEvent.AutomaticExported -> resources.getString(
        R.string.backup_automatic_exported,
        formatBytes(event.sizeBytes, resources),
    )

    BackupEvent.AutomaticDeleted -> resources.getString(R.string.backup_automatic_deleted)

    is BackupEvent.Failed -> errorMessage(resources, event.code)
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
