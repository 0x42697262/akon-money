package com.wineff.akonmoney.ui.feature.backup

import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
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
        viewModel.onRestorePicked(BACKUP_URI)
        advanceUntilIdle()
        assertIs<BackupDialog.ConfirmRestore>(viewModel.state.value.dialog)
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

    @Test
    fun `the screen shows the database stats`() = runTest(dispatcher) {
        val viewModel = started()
        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals(2_169, state.stats?.expenseCount)
    }

    @Test
    fun `opening Backup renders no CSV export to measure it`() = runTest(dispatcher) {
        started()

        assertEquals(emptyList(), backup.sized)
    }

    @Test
    fun `file names carry today's date`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals("akon-money-backup-2026-11-15.db", viewModel.backupFileName())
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
