package com.wineff.akonmoney.ui.feature.backup

import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-15T04:00:00Z"), ZoneId.of("Asia/Manila"))
private const val BACKUP_URI = "content://docs/backup.db"
private const val CSV_URI = "content://docs/expenses.csv"
private const val CSV_ERROR = "line 3: USD rows need an exchange rate; only PHP rows can be imported"
private const val CSV_ERROR_LINE = 3L
private val CSV_ERROR_CODE = ErrorCode.CsvRateRequired(CSV_ERROR_LINE, "USD", "PHP")

class BackupViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val backup = FakeBackupRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a core error keeps backup and restore usable and retry loads the stats again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val guarded =
            object : BackupRepository by backup {
                override fun stats(): Flow<DbStats> = failure.guard(backup.stats())
            }
        val viewModel = BackupViewModel(guarded, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)
        assertNull(viewModel.state.value.stats)
        viewModel.openCsvExport()
        advanceUntilIdle()
        assertIs<BackupDialog.CsvExport>(viewModel.state.value.dialog)
        viewModel.dismiss()

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(backup.stats.value, viewModel.state.value.stats)
    }

    private fun TestScope.started(): BackupViewModel {
        val viewModel = BackupViewModel(backup, CLOCK)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun BackupViewModel.csvDialog(): BackupDialog.CsvExport = assertIs(state.value.dialog)

    @Test
    fun `the screen shows the database stats and the default csv size`() = runTest(dispatcher) {
        val viewModel = started()
        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals(2_169, state.stats?.expenseCount)
        assertEquals(FakeBackupRepository.sizeFor(DEFAULT_COLUMNS).toLong(), state.defaultCsvSize)
    }

    @Test
    fun `file names carry today's date`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals("akon-money-backup-2026-11-15.db", viewModel.backupFileName())
        assertEquals("akon-money-2026-11-15.csv", viewModel.csvFileName())
    }

    @Test
    fun `create backup snapshots into the picked document`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.events.test {
            viewModel.createBackup(BACKUP_URI)
            assertEquals(BackupEvent.BackupCreated(backup.snapshotSize), awaitItem())
        }
        assertEquals(listOf<FileLocation>(FileLocation.Document(BACKUP_URI)), backup.snapshots)
        assertNull(viewModel.state.value.task)
    }

    @Test
    fun `restore validates, confirms once with the backup's counts, then restores`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.onRestorePicked(BACKUP_URI)
        advanceUntilIdle()
        assertEquals(BackupDialog.ConfirmRestore(BACKUP_URI, backup.summary), viewModel.state.value.dialog)
        assertTrue(backup.restored.isEmpty())

        viewModel.events.test {
            viewModel.confirmRestore()
            assertEquals(BackupEvent.Restored, awaitItem())
        }
        assertEquals(listOf<FileLocation>(FileLocation.Document(BACKUP_URI)), backup.restored)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `dismissing the confirmation leaves the data alone`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.onRestorePicked(BACKUP_URI)
        advanceUntilIdle()
        viewModel.dismiss()
        viewModel.confirmRestore()
        advanceUntilIdle()
        assertTrue(backup.restored.isEmpty())
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `an invalid backup reports the store's error and opens no dialog`() = runTest(dispatcher) {
        backup.failure = DomainError.Validation(ErrorCode.BackupTableMissing("expenses"), "not an akon-money database")
        val viewModel = started()
        viewModel.events.test {
            viewModel.onRestorePicked(BACKUP_URI)
            assertEquals(BackupEvent.Failed(ErrorCode.BackupTableMissing("expenses")), awaitItem())
        }
        assertNull(viewModel.state.value.dialog)
        assertTrue(backup.restored.isEmpty())
    }

    @Test
    fun `restored data refreshes the database line`() = runTest(dispatcher) {
        val viewModel = started()
        backup.stats.value = backup.stats.value.copy(expenseCount = 12)
        advanceUntilIdle()
        assertEquals(12, viewModel.state.value.stats?.expenseCount)
    }

    @Test
    fun `the csv dialog starts from the store's default columns, all enabled`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCsvExport()
        advanceUntilIdle()
        val dialog = viewModel.csvDialog()
        assertEquals(DEFAULT_COLUMNS, dialog.columns.map { it.column })
        assertEquals(DEFAULT_COLUMNS.size, dialog.selectedCount)
        assertEquals(CsvSize.Known(FakeBackupRepository.sizeFor(DEFAULT_COLUMNS).toLong()), dialog.size)
    }

    @Test
    fun `disabling, renaming and flagging columns updates the live size`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCsvExport()
        advanceUntilIdle()

        viewModel.toggleColumn(CsvColumnKey.Id)
        viewModel.toggleColumn(CsvColumnKey.CurrencyExponent)
        viewModel.renameColumn(CsvColumnKey.Notes, "Note")
        viewModel.setFlag(CsvColumnKey.Tags, CsvFlag.TagsAsIds, true)
        advanceUntilIdle()

        val dialog = viewModel.csvDialog()
        val selected = dialog.columns.filter { it.enabled }.map { it.forExport() }
        assertEquals(DEFAULT_COLUMNS.size - 2, dialog.selectedCount)
        assertEquals("Note", selected.first { it.key == CsvColumnKey.Notes }.header)
        assertTrue(selected.first { it.key == CsvColumnKey.Tags }.tagsAsIds)
        assertEquals(CsvSize.Known(FakeBackupRepository.sizeFor(selected).toLong()), dialog.size)
        assertEquals(selected, backup.sized.last())
    }

    @Test
    fun `moving a column reorders it and stops at the ends`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCsvExport()
        advanceUntilIdle()

        viewModel.moveColumn(CsvColumnKey.Tags, BackupConstants.MOVE_UP)
        viewModel.moveColumn(CsvColumnKey.Id, BackupConstants.MOVE_UP)
        advanceUntilIdle()

        val keys = viewModel.csvDialog().columns.map { it.key }
        assertEquals(CsvColumnKey.Id, keys.first())
        assertEquals(listOf(CsvColumnKey.Tags, CsvColumnKey.SpentAt), keys.takeLast(2))
    }

    @Test
    fun `no selected column means nothing to export`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCsvExport()
        advanceUntilIdle()
        CsvColumnKey.entries.forEach(viewModel::toggleColumn)
        advanceUntilIdle()

        val dialog = viewModel.csvDialog()
        assertFalse(dialog.canExport)
        assertEquals(CsvSize.Known(0), dialog.size)
        viewModel.exportCsv(CSV_URI)
        advanceUntilIdle()
        assertTrue(backup.exported.isEmpty())
    }

    @Test
    fun `export writes the selected columns with blank headers falling back to the default`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openCsvExport()
        advanceUntilIdle()
        viewModel.renameColumn(CsvColumnKey.Notes, "  ")
        viewModel.toggleColumn(CsvColumnKey.Id)

        viewModel.events.test {
            viewModel.exportCsv(CSV_URI)
            val event = assertIs<BackupEvent.CsvExported>(awaitItem())
            val (columns, target) = backup.exported.single()
            assertEquals(FileLocation.Document(CSV_URI), target)
            assertEquals(DEFAULT_COLUMNS.drop(1), columns)
            assertEquals(FakeBackupRepository.sizeFor(columns).toLong(), event.sizeBytes)
        }
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `import reports how many expenses arrived`() = runTest(dispatcher) {
        backup.imported = 2_169
        val viewModel = started()
        viewModel.events.test {
            viewModel.importCsv(CSV_URI)
            assertEquals(BackupEvent.CsvImported(2_169), awaitItem())
        }
    }

    @Test
    fun `import reports the tags it created`() = runTest(dispatcher) {
        backup.imported = 12
        backup.createdTags = 3
        val viewModel = started()
        viewModel.events.test {
            viewModel.importCsv(CSV_URI)
            assertEquals(BackupEvent.CsvImported(12, createdTags = 3), awaitItem())
        }
    }

    @Test
    fun `import shows the store's line-numbered error`() = runTest(dispatcher) {
        backup.importFailure = DomainError.Validation(CSV_ERROR_CODE, CSV_ERROR)
        val viewModel = started()
        viewModel.events.test {
            viewModel.importCsv(CSV_URI)
            assertEquals(BackupEvent.Failed(CSV_ERROR_CODE), awaitItem())
        }
        assertNull(viewModel.state.value.task)
    }
}
