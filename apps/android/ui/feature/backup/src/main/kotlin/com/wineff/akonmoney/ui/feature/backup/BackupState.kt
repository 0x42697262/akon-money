package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.ui.core.state.LoadState

enum class BackupTask { Creating, Checking, Restoring, Exporting, Importing, Deleting }

enum class CsvFlag { TagsAsIds, AmountMinorDivided, SpentAtDateOnly }

@Immutable
data class CsvColumnDraft(val column: CsvColumn, val defaultHeader: String, val enabled: Boolean = true) {
    val key: CsvColumnKey get() = column.key

    val flag: CsvFlag?
        get() = when (column.key) {
            CsvColumnKey.Tags -> CsvFlag.TagsAsIds
            CsvColumnKey.AmountMinor -> CsvFlag.AmountMinorDivided
            CsvColumnKey.SpentAt -> CsvFlag.SpentAtDateOnly
            else -> null
        }

    fun flagValue(flag: CsvFlag): Boolean = when (flag) {
        CsvFlag.TagsAsIds -> column.tagsAsIds
        CsvFlag.AmountMinorDivided -> column.amountMinorDivided
        CsvFlag.SpentAtDateOnly -> column.spentAtDateOnly
    }

    fun withFlag(flag: CsvFlag, value: Boolean): CsvColumnDraft = copy(
        column =
        when (flag) {
            CsvFlag.TagsAsIds -> column.copy(tagsAsIds = value)
            CsvFlag.AmountMinorDivided -> column.copy(amountMinorDivided = value)
            CsvFlag.SpentAtDateOnly -> column.copy(spentAtDateOnly = value)
        },
    )

    fun forExport(): CsvColumn = column.copy(header = column.header.trim().ifEmpty { defaultHeader })
}

sealed interface CsvSize {
    data object Loading : CsvSize

    data class Known(val bytes: Long) : CsvSize

    data object Unavailable : CsvSize
}

sealed interface BackupDialog {
    data class ConfirmRestore(val uri: String, val summary: BackupSummary) : BackupDialog

    data class DeleteAutomatic(val fileName: String) : BackupDialog

    data class CsvExport(val columns: List<CsvColumnDraft>, val size: CsvSize) : BackupDialog {
        val selectedCount: Int get() = columns.count { it.enabled }

        val canExport: Boolean get() = selectedCount > 0
    }
}

sealed interface BackupEvent {
    data class BackupCreated(val sizeBytes: Long) : BackupEvent

    data object Restored : BackupEvent

    data class CsvExported(val sizeBytes: Long) : BackupEvent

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
