package com.wineff.akonmoney.ui.feature.backup

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.lang.reflect.InvocationHandler
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertTrue

class BackupSignedInTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the signed-in restore warning holds even when the automatic backups cannot be listed`() = runTest(dispatcher) {
        val status = MutableStateFlow(SyncStatus(SyncState.SignedOut, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0))
        val handler =
            InvocationHandler { _, method, _ ->
                when (method.name) {
                    "getConfigured" -> true
                    "status" -> status
                    "hashCode" -> 0
                    "toString" -> "FailingListing"
                    else -> error("not used: " + method.name)
                }
            }
        val base =
            Proxy.newProxyInstance(SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java), handler)
                as SyncRepository
        val sync =
            object : SyncRepository by base {
                override suspend fun automaticBackups() = throw DomainError.Storage("synthetic listing failure")
            }
        val viewModel =
            BackupViewModel(FakeBackupRepository(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), sync)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        status.value = status.value.copy(state = SyncState.SignedIn)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.signedIn)
    }

    @Test
    fun `when the sync status cannot be read the restore warning stays on`() = runTest(dispatcher) {
        val handler =
            InvocationHandler { _, method, _ ->
                when (method.name) {
                    "getConfigured" -> true
                    "status" -> flow<SyncStatus> { throw DomainError.Storage("synthetic status failure") }
                    "hashCode" -> 0
                    "toString" -> "FailingStatus"
                    else -> error("not used: " + method.name)
                }
            }
        val sync =
            Proxy.newProxyInstance(SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java), handler)
                as SyncRepository
        val viewModel =
            BackupViewModel(FakeBackupRepository(), Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), sync)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertTrue(viewModel.state.value.signedIn)
    }
}
