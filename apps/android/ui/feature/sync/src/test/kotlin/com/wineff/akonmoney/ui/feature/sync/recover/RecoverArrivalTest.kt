package com.wineff.akonmoney.ui.feature.sync.recover

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.KEY
import com.wineff.akonmoney.ui.feature.sync.LAST_GROUP
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val NEW = "mango river jeepney window"
private const val BACKUP = "akon-money-before-sign-in-2026-11-15.db"

class RecoverArrivalTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.recovered(sync: FakeSync, saved: SavedStateHandle = SavedStateHandle()): RecoverViewModel {
        val viewModel = RecoverViewModel(saved, sync, "juan", dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.recoveryKey.type(KEY)
        advanceUntilIdle()
        viewModel.checkKey()
        advanceUntilIdle()
        viewModel.newPassphrase.type(NEW)
        viewModel.confirmation.type(NEW)
        advanceUntilIdle()
        viewModel.recover()
        advanceUntilIdle()
        return viewModel
    }

    private fun RecoverViewModel.syncedArrival(): Arrival =
        assertIs<RecoverStage.Syncing>(state.value.stage).sync.arrival

    @Test
    fun `an interrupted empty account recovery still needs a new key before upload`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val sync = FakeSync().apply { signInResults += SignInResult.CompletedEmptyAccount(CharArray(0)) }
        val original = recovered(sync, saved)
        assertEquals(RecoverStage.Key, original.state.value.stage)
        val restored = RecoverViewModel(saved.afterProcessDeath(), FakeSync(), "juan", dispatcher)
        backgroundScope.launch { restored.state.collect {} }
        restored.keepKey()
        advanceUntilIdle()
        assertIs<RecoverStage.AfterRecovery>(restored.state.value.stage)
        restored.newPassphrase.type(NEW)
        restored.choose(AfterRecoveryChoice.NewRecoveryKey)
        advanceUntilIdle()
        restored.lastGroup.type(LAST_GROUP)
        restored.confirmKey()
        advanceUntilIdle()
        val syncResult = assertIs<RecoverStage.Syncing>(restored.state.value.stage).sync
        assertEquals(FirstSyncDirection.Upload, syncResult.direction)
    }

    @Test
    fun `a recovery that re-joins keeps the summary of the offline changes`() = runTest(dispatcher) {
        val viewModel = recovered(FakeSync().apply { signInResults += SignInResult.Rejoined(12, 1, 2) })
        viewModel.keepKey()
        advanceUntilIdle()
        assertEquals(Arrival.Recovered(Arrival.Rejoined(12, 1, 2)), viewModel.syncedArrival())
    }

    @Test
    fun `a recovery that joins names the backup, also after a new key and after process death`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = recovered(FakeSync(), saved)
        val restored = RecoverViewModel(saved.afterProcessDeath(), FakeSync(), "juan", dispatcher)
        backgroundScope.launch { restored.state.collect {} }
        assertEquals(Arrival.Joined(BACKUP), assertIs<RecoverStage.AfterRecovery>(restored.state.value.stage).arrival)

        viewModel.choose(AfterRecoveryChoice.NewRecoveryKey)
        advanceUntilIdle()
        viewModel.lastGroup.type(LAST_GROUP)
        viewModel.confirmKey()
        advanceUntilIdle()
        assertEquals(Arrival.Recovered(Arrival.Joined(BACKUP)), viewModel.syncedArrival())
    }

    @Test
    fun `recovering an empty account uploads this phone's data and says so`() = runTest(dispatcher) {
        val viewModel =
            recovered(FakeSync().apply { signInResults += SignInResult.CompletedEmptyAccount(CharArray(0)) })
        viewModel.lastGroup.type(LAST_GROUP)
        viewModel.confirmKey()
        advanceUntilIdle()
        val sync = assertIs<RecoverStage.Syncing>(viewModel.state.value.stage).sync
        assertEquals(Arrival.Recovered(Arrival.CompletedEmptyAccount), sync.arrival)
        assertEquals(FirstSyncDirection.Upload, sync.direction)
    }
}
