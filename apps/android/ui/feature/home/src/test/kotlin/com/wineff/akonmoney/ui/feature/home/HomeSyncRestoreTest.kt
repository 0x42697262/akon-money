package com.wineff.akonmoney.ui.feature.home

import androidx.lifecycle.SavedStateHandle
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
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private val RESTORE_CLOCK = Clock.fixed(Instant.parse("2026-11-14T10:00:00Z"), ZoneOffset.UTC)
private const val BACKUP_URI = "content://backup.db"

private fun syncIn(state: SyncState): SyncRepository {
    val status = MutableStateFlow(SyncStatus(state, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0))
    return Proxy.newProxyInstance(SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java)) {
            _,
            method,
            _,
        ->
        when (method.name) {
            "status" -> status
            "hashCode" -> 0
            "toString" -> "SyncIn"
            else -> error("not used: " + method.name)
        }
    } as SyncRepository
}

class HomeSyncRestoreTest {
    private val dispatcher = StandardTestDispatcher()
    private val backup = FakeBackupRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.picked(sync: SyncRepository?): HomeDialog? {
        val viewModel =
            HomeViewModel(
                SavedStateHandle(),
                FakeExpenseRepository(),
                FakeReportRepository(),
                FakePreferencesRepository(),
                FakeCurrencyRepository(),
                backup,
                RESTORE_CLOCK,
                sync,
            )
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.onBackupPicked(BACKUP_URI)
        advanceUntilIdle()
        return viewModel.state.value.dialog
    }

    @Test
    fun `a restore from the empty Home warns when the phone is signed in to sync`() = runTest(dispatcher) {
        assertEquals(
            HomeDialog.ConfirmRestore(BACKUP_URI, backup.summary, signedIn = true),
            picked(syncIn(SyncState.SignedIn)),
        )
        assertEquals(
            HomeDialog.ConfirmRestore(BACKUP_URI, backup.summary, signedIn = false),
            picked(syncIn(SyncState.SignedOut)),
        )
        assertEquals(HomeDialog.ConfirmRestore(BACKUP_URI, backup.summary, signedIn = false), picked(null))
    }
}
