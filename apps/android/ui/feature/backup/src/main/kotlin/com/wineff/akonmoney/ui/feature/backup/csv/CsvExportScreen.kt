package com.wineff.akonmoney.ui.feature.backup.csv

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalSnackbarHostState
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.routeViewModel
import com.wineff.akonmoney.ui.feature.backup.BackupConstants
import com.wineff.akonmoney.ui.feature.backup.R
import kotlinx.coroutines.launch

@Composable
fun CsvExportScreen() {
    val viewModel = routeViewModel<CsvExportViewModel>(Route.CsvExport)
    val state by viewModel.state.collectAsStateWithLifecycle()
    val navigator = LocalRouteNavigator.current
    val snackbarHostState = LocalSnackbarHostState.current
    val context = LocalContext.current
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()
    val createCsv =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(BackupConstants.CSV_MIME_TYPE)) {
            it?.let { uri -> viewModel.save(uri.toString()) }
        }
    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            if (event is CsvExportEvent.Share) {
                shareCsv(context, event.uri, resources.getString(R.string.csv_share_chooser))
            } else {
                scope.launch { snackbarHostState.showSnackbar(messageOf(event, resources)) }
            }
        }
    }
    val actions =
        remember(viewModel, navigator) {
            CsvExportActions(
                onBack = navigator::back,
                onPreset = viewModel::choosePreset,
                onSavedPreset = viewModel::chooseSaved,
                onCustomPreset = viewModel::chooseCustom,
                onDeletePreset = viewModel::deletePreset,
                onRange = viewModel::setRange,
                onCustomRange = viewModel::setCustomRange,
                onCurrency = viewModel::setCurrency,
                onRemoveTag = viewModel::removeTag,
                onOpenSheet = viewModel::openSheet,
                onCloseSheet = viewModel::closeSheet,
                onToggleColumn = viewModel::toggleColumn,
                onRenameColumn = viewModel::renameColumn,
                onMoveColumn = viewModel::moveColumn,
                onAmountsDivided = viewModel::setAmountsDivided,
                onDateOnly = viewModel::setDateOnly,
                onTagsAsIds = viewModel::setTagsAsIds,
                onSeparator = viewModel::setSeparator,
                onSavePreset = viewModel::savePreset,
                tagPicker =
                TagPickerActions(
                    onToggle = viewModel::cycleTag,
                    onRemove = viewModel::removeTag,
                    onQuery = viewModel::tagsQuery,
                    onCategory = viewModel::tagsCategory,
                    onDone = viewModel::closeSheet,
                    onDismiss = viewModel::closeSheet,
                ),
                onShare = viewModel::share,
                onSave = { createCsv.launch(viewModel.fileName()) },
            )
        }
    CsvExportContent(state, actions, snackbarHostState)
}

private fun shareCsv(context: Context, uri: String, title: String) {
    val parsed = Uri.parse(uri)
    val send =
        Intent(Intent.ACTION_SEND).apply {
            type = BackupConstants.CSV_MIME_TYPE
            putExtra(Intent.EXTRA_STREAM, parsed)
            clipData = ClipData.newRawUri(null, parsed)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(Intent.createChooser(send, title))
}

private fun messageOf(event: CsvExportEvent, resources: Resources): String = when (event) {
    is CsvExportEvent.Saved -> resources.getString(
        R.string.backup_csv_exported,
        formatBytes(event.sizeBytes, resources),
    )

    is CsvExportEvent.PresetSaved -> resources.getString(R.string.csv_preset_saved, event.name)

    is CsvExportEvent.Failed -> errorMessage(resources, event.code)

    is CsvExportEvent.Share -> ""
}
