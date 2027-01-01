package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.ui.core.state.LoadState

enum class BackupTask { Creating, Checking, Restoring, Exporting, Importing, Deleting }

sealed interface BackupDialog {
    data class ConfirmRestore(val uri: String, val summary: BackupSummary) : BackupDialog

    data class DeleteAutomatic(val fileName: String) : BackupDialog
}

sealed interface BackupEvent {
    data class BackupCreated(val sizeBytes: Long) : BackupEvent

    data object Restored : BackupEvent

    data class CsvImported(val count: Int, val createdTags: Int = 0) : BackupEvent

    data class AutomaticExported(val sizeBytes: Long) : BackupEvent

    data object AutomaticDeleted : BackupEvent

    data class Failed(val code: ErrorCode) : BackupEvent
}

@Immutable
data class BackupSync(val signedIn: Boolean, val backups: List<AutomaticBackup>, val totalBytes: Long)

@Immutable
data class BackupState(
    val load: LoadState = LoadState.Loading,
    val stats: DbStats? = null,
    val defaultCsvSize: Long? = null,
    val task: BackupTask? = null,
    val dialog: BackupDialog? = null,
    val sync: BackupSync? = null,
    val signedIn: Boolean = false,
) {
    val busy: Boolean get() = task != null
}
