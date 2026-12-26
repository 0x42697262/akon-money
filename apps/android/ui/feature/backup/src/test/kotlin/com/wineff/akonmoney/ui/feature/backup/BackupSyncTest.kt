package com.wineff.akonmoney.ui.feature.backup

import app.cash.turbine.test
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.AutomaticBackupKind
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.Continuation
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK: Clock = Clock.fixed(Instant.parse("2026-11-15T04:00:00Z"), ZoneId.of("Asia/Manila"))
private const val JOIN = "akon-money-before-sign-in-2026-11-15.db"
private const val REJOIN = "akon-money-before-re-join-2026-11-10.db"
private const val EXPORT_URI = "content://docs/copy.db"

private class AutomaticBackups(state: SyncState, val configured: Boolean = true) {
    val status = MutableStateFlow(SyncStatus(state, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0))
    var listed =
        listOf(
            AutomaticBackup(JOIN, AutomaticBackupKind.BeforeSignIn, 1_258_291),
            AutomaticBackup(REJOIN, AutomaticBackupKind.BeforeRejoin, 1_000_000),
        )
    val calls = mutableListOf<Pair<String, List<Any?>>>()

    val repository: SyncRepository =
        Proxy.newProxyInstance(SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java)) {
                _,
                method,
                args,
            ->
            val values = args.orEmpty().filterNot { it is Continuation<*> }
            when (method.name) {
                "getConfigured" -> configured

                "status" -> status

                "automaticBackups" -> listed

                "exportAutomaticBackup" -> {
                    calls += method.name to values
                    listed.first { it.fileName == values[0] }.bytes
                }

                "deleteAutomaticBackup" -> {
                    calls += method.name to values
                    listed = listed.filterNot { it.fileName == values[0] }
                    Unit
                }

                "hashCode" -> 0

                "toString" -> "AutomaticBackups"

                else -> error("not used: " + method.name)
            }
        } as SyncRepository
}

class BackupSyncTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: SyncRepository?): BackupViewModel {
        val viewModel = BackupViewModel(FakeBackupRepository(), CLOCK, sync)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `automatic backups are listed with their sizes and total, and a signed-in restore is flagged`() =
        runTest(dispatcher) {
            val viewModel = started(AutomaticBackups(SyncState.SignedIn).repository)
            val sync = viewModel.state.value.sync
            assertEquals(listOf(JOIN, REJOIN), sync?.backups?.map { it.fileName })
            assertEquals(2_258_291L, sync?.totalBytes)
            assertTrue(sync?.signedIn == true)
        }

    @Test
    fun `a signed-out phone restores as before and a build without sync shows no section`() = runTest(dispatcher) {
        assertFalse(started(AutomaticBackups(SyncState.SignedOut).repository).state.value.sync?.signedIn ?: true)
        assertNull(started(AutomaticBackups(SyncState.NotConfigured, configured = false).repository).state.value.sync)
        assertNull(started(null).state.value.sync)
    }

    @Test
    fun `an automatic backup is exported to the chosen file`() = runTest(dispatcher) {
        val fake = AutomaticBackups(SyncState.SignedIn)
        val viewModel = started(fake.repository)
        viewModel.events.test {
            viewModel.exportAutomatic(JOIN, EXPORT_URI)
            advanceUntilIdle()
            assertEquals(BackupEvent.AutomaticExported(1_258_291), awaitItem())
        }
        assertEquals(
            listOf("exportAutomaticBackup" to listOf<Any?>(JOIN, FileLocation.Document(EXPORT_URI))),
            fake.calls,
        )
    }

    @Test
    fun `deleting an automatic backup asks first, then the list follows`() = runTest(dispatcher) {
        val fake = AutomaticBackups(SyncState.SignedIn)
        val viewModel = started(fake.repository)
        viewModel.askDeleteAutomatic(JOIN)
        advanceUntilIdle()
        assertEquals(BackupDialog.DeleteAutomatic(JOIN), viewModel.state.value.dialog)
        assertTrue(fake.calls.isEmpty())

        viewModel.confirmDeleteAutomatic()
        advanceUntilIdle()
        assertEquals(listOf("deleteAutomaticBackup" to listOf<Any?>(JOIN)), fake.calls)
        assertEquals(listOf(REJOIN), viewModel.state.value.sync?.backups?.map { it.fileName })
        assertNull(viewModel.state.value.dialog)
    }
}
