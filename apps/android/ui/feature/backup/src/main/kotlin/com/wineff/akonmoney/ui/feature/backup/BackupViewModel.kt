package com.wineff.akonmoney.ui.feature.backup

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.catchDomainError
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

class BackupViewModel(
    private val backup: BackupRepository,
    private val clock: Clock,
    private val sync: SyncRepository? = null,
) : ViewModel() {
    private val task = MutableStateFlow<BackupTask?>(null)
    private val restore = MutableStateFlow<BackupDialog.ConfirmRestore?>(null)
    private val deleting = MutableStateFlow<BackupDialog.DeleteAutomatic?>(null)
    private val automaticReloads = MutableStateFlow(0)
    private val eventChannel = Channel<BackupEvent>(Channel.BUFFERED)
    private val loadRetry = LoadRetry()

    val events: Flow<BackupEvent> = eventChannel.receiveAsFlow()

    private val stats = backup.stats()
    private val defaultSize =
        stats.mapLatest { sizeOf(backup.defaultCsvColumns()) }.onStart { emit(null) }

    private val database =
        combine(stats, defaultSize) { stats, size -> Database(LoadState.Content, stats, size) }
            .recoverLoad(loadRetry) { Database(LoadState.Error, stats = null, csvSize = null) }

    private val syncSection: Flow<BackupSync?> = syncSection()
    private val signedIn: Flow<Boolean> = signedIn()

    private val dialogs = combine(restore, deleting) { confirm, delete -> confirm ?: delete }

    val state: StateFlow<BackupState> =
        combine(database, task, dialogs, syncSection, signedIn) { database, task, dialog, section, signed ->
            BackupState(
                load = database.load,
                stats = database.stats,
                defaultCsvSize = database.csvSize,
                task = task,
                dialog = dialog,
                sync = section,
                signedIn = signed,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(BackupConstants.STOP_TIMEOUT_MILLIS),
            BackupState(),
        )

    fun retry() = loadRetry.retry()

    fun backupFileName(): String = BackupConstants.BACKUP_FILE_PREFIX + today() + BackupConstants.BACKUP_FILE_SUFFIX

    fun createBackup(uri: String) = perform(BackupTask.Creating) {
        val size = backup.snapshot(FileLocation.Document(uri))
        eventChannel.send(BackupEvent.BackupCreated(size))
    }

    fun onRestorePicked(uri: String) = perform(BackupTask.Checking) {
        val summary = backup.validate(FileLocation.Document(uri))
        restore.value = BackupDialog.ConfirmRestore(uri, summary)
    }

    fun confirmRestore() {
        val pending = restore.value ?: return
        restore.value = null
        perform(BackupTask.Restoring) {
            backup.restore(FileLocation.Document(pending.uri))
            eventChannel.send(BackupEvent.Restored)
        }
    }

    fun importCsv(uri: String) = perform(BackupTask.Importing) {
        val result = backup.importCsv(FileLocation.Document(uri))
        eventChannel.send(BackupEvent.CsvImported(result.imported, result.createdTags))
    }

    fun exportAutomatic(fileName: String, uri: String) {
        val repository = sync ?: return
        perform(BackupTask.Exporting) {
            val size = repository.exportAutomaticBackup(fileName, FileLocation.Document(uri))
            eventChannel.send(BackupEvent.AutomaticExported(size))
        }
    }

    fun askDeleteAutomatic(fileName: String) {
        deleting.value = BackupDialog.DeleteAutomatic(fileName)
    }

    fun confirmDeleteAutomatic() {
        val repository = sync ?: return
        val pending = deleting.value ?: return
        deleting.value = null
        perform(BackupTask.Deleting) {
            repository.deleteAutomaticBackup(pending.fileName)
            automaticReloads.update { it + 1 }
            eventChannel.send(BackupEvent.AutomaticDeleted)
        }
    }

    fun dismiss() {
        restore.value = null
        deleting.value = null
    }

    private suspend fun sizeOf(columns: List<CsvColumn>): Long? = try {
        backup.exportCsv(columns).size.toLong()
    } catch (_: DomainError) {
        null
    }

    private fun today(): String = LocalDate.now(clock).toString()

    private fun perform(kind: BackupTask, block: suspend () -> Unit) {
        if (task.value != null) return
        task.value = kind
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(BackupEvent.Failed(error.code))
            } finally {
                task.value = null
            }
        }
    }

    private fun syncSection(): Flow<BackupSync?> {
        val repository = sync?.takeIf { it.configured } ?: return flowOf(null)
        return combine(repository.status(), automaticReloads) { status, _ -> status.state }
            .mapLatest { current ->
                val backups = repository.automaticBackups()
                BackupSync(current in SIGNED_IN_STATES, backups, backups.totalBytes())
            }.catchDomainError { null }
    }

    private fun signedIn(): Flow<Boolean> {
        val repository = sync?.takeIf { it.configured } ?: return flowOf(false)
        return repository.status().map { it.state in SIGNED_IN_STATES }.catchDomainError { true }
    }

    private data class Database(val load: LoadState, val stats: DbStats?, val csvSize: Long?)
}

private val SIGNED_IN_STATES = setOf(SyncState.SignedIn, SyncState.Resuming, SyncState.IdentityUnknown)

private fun List<AutomaticBackup>.totalBytes(): Long {
    var total = 0L
    for (backup in this) total += backup.bytes
    return total
}
