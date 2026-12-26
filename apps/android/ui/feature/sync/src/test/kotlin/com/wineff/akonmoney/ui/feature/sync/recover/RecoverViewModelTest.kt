package com.wineff.akonmoney.ui.feature.sync.recover

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.KEY
import com.wineff.akonmoney.ui.feature.sync.LAST_GROUP
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.isWiped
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
import kotlin.test.assertTrue

private const val NEW_PASSPHRASE = "mango river jeepney window"
private val JOINED = Arrival.Joined("akon-money-before-sign-in-2026-11-15.db")

class RecoverViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: FakeSync, saved: SavedStateHandle = SavedStateHandle()): RecoverViewModel {
        val viewModel = RecoverViewModel(saved, sync, "juan", dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.recovered(sync: FakeSync, saved: SavedStateHandle = SavedStateHandle()): RecoverViewModel {
        val viewModel = started(sync, saved)
        viewModel.recoveryKey.type(KEY.lowercase())
        advanceUntilIdle()
        viewModel.checkKey()
        advanceUntilIdle()
        viewModel.newPassphrase.type(NEW_PASSPHRASE)
        viewModel.confirmation.type(NEW_PASSPHRASE)
        advanceUntilIdle()
        viewModel.recover()
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `an empty account on a phone with data needs both confirmations for this attempt only`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["recover"] = ErrorCode.SyncSignInReplacesData }
        val viewModel = recovered(sync)
        sync.failures["recover"] = ErrorCode.SyncAccountEmpty
        viewModel.confirmReplace()
        advanceUntilIdle()
        assertEquals(RecoverDialog.BecomeAccountData, viewModel.state.value.dialog)
        sync.failures["recover"] = ErrorCode.SyncNetworkFailed
        viewModel.confirmBecomeAccountData()
        advanceUntilIdle()
        assertEquals(
            SignInConfirmations(replaceLocalData = true, becomeAccountData = true),
            sync.named("recover").last().values.last(),
        )
        viewModel.recover()
        advanceUntilIdle()
        assertEquals(SignInConfirmations(), sync.named("recover").last().values.last())
    }

    @Test
    fun `after process death during key display the invalidated key cannot be kept`() = runTest(dispatcher) {
        AfterRecoveryChoice.entries.forEach { choice ->
            val saved = SavedStateHandle()
            val original = recovered(FakeSync(), saved)
            original.choose(choice)
            advanceUntilIdle()
            assertEquals(RecoverStage.Key, original.state.value.stage)
            val sync = FakeSync()
            val restored = started(sync, saved.afterProcessDeath())
            restored.keepKey()
            advanceUntilIdle()
            assertTrue(sync.named("syncNow").isEmpty())
            restored.newPassphrase.type(NEW_PASSPHRASE)
            restored.choose(AfterRecoveryChoice.NewRecoveryKey)
            advanceUntilIdle()
            assertEquals(RecoverStage.Key, restored.state.value.stage)
        }
    }

    @Test
    fun `a typo in the recovery key is caught on the phone before anything is sent`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["checkKey"] = ErrorCode.SyncRecoveryKeyTypo }
        val viewModel = started(sync)
        viewModel.recoveryKey.type("ABCDE-FGHJK")
        advanceUntilIdle()
        viewModel.checkKey()
        advanceUntilIdle()
        assertEquals(RecoverStage.EnterKey(error = ErrorCode.SyncRecoveryKeyTypo), viewModel.state.value.stage)
        assertTrue(sync.named("recover").isEmpty())

        sync.failures.clear()
        viewModel.checkKey()
        advanceUntilIdle()
        assertEquals(RecoverStage.NewPassphrase(), viewModel.state.value.stage)
        assertTrue(sync.heldSecrets.all { it.isWiped() })
    }

    @Test
    fun `recovery sends the key and the new passphrase, wipes the key and suggests a new key`() = runTest(dispatcher) {
        val sync = FakeSync()
        val viewModel = recovered(sync)
        val call = sync.named("recover").single()
        assertEquals(listOf(KEY.lowercase(), NEW_PASSPHRASE), call.secrets)
        assertEquals(listOf<Any?>("juan", SignInConfirmations()), call.values)
        assertEquals(0, viewModel.recoveryKey.text.length)
        assertEquals(RecoverStage.AfterRecovery(JOINED), viewModel.state.value.stage)
        assertTrue(sync.heldSecrets.all { it.isWiped() })
    }

    @Test
    fun `rotating keys after recovery uses the new passphrase and shows the new key`() = runTest(dispatcher) {
        val sync = FakeSync()
        val viewModel = recovered(sync)
        viewModel.choose(AfterRecoveryChoice.RotateKeys)
        advanceUntilIdle()
        assertEquals(listOf(NEW_PASSPHRASE), sync.named("rotate").single().secrets)
        assertEquals(RecoverStage.Key, viewModel.state.value.stage)
        assertEquals(0, viewModel.newPassphrase.text.length)

        viewModel.lastGroup.type(LAST_GROUP)
        viewModel.confirmKey()
        advanceUntilIdle()
        assertEquals(
            RecoverStage.Syncing(FirstSync.Done(FirstSyncDirection.Download, Arrival.Recovered(JOINED), 5, 2)),
            viewModel.state.value.stage,
        )
    }

    @Test
    fun `a new recovery key alone replaces the key, and keeping the old one goes on to sync`() = runTest(dispatcher) {
        val sync = FakeSync()
        val viewModel = recovered(sync)
        viewModel.choose(AfterRecoveryChoice.NewRecoveryKey)
        advanceUntilIdle()
        assertEquals(listOf(NEW_PASSPHRASE), sync.named("replaceKey").single().secrets)

        val keeping = recovered(FakeSync())
        keeping.keepKey()
        advanceUntilIdle()
        assertIs<RecoverStage.Syncing>(keeping.state.value.stage)
        assertEquals(0, keeping.newPassphrase.text.length)
    }

    @Test
    fun `a wrong key or account goes back to the key with the reason`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["recover"] = ErrorCode.SyncRecoveryFailed }
        val viewModel = recovered(sync)
        assertEquals(RecoverStage.EnterKey(error = ErrorCode.SyncRecoveryFailed), viewModel.state.value.stage)
    }

    @Test
    fun `a phone holding another account's data asks before replacing it`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["recover"] = ErrorCode.SyncSignInReplacesData }
        val viewModel = recovered(sync)
        assertEquals(RecoverDialog.ReplaceData, viewModel.state.value.dialog)
        sync.failures.clear()
        viewModel.confirmReplace()
        advanceUntilIdle()
        assertEquals(SignInConfirmations(replaceLocalData = true), sync.named("recover").last().values[1])
        assertEquals(RecoverStage.AfterRecovery(JOINED), viewModel.state.value.stage)
    }

    @Test
    fun `after process death the suggestion asks for the passphrase again and no secret is kept`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            recovered(FakeSync(), saved)
            val restoredState = saved.afterProcessDeath()
            assertTrue(
                restoredState.keys().none { key ->
                    val value = restoredState.get<Any?>(key).toString()
                    value.contains(NEW_PASSPHRASE) || value.contains(KEY) || value.contains(KEY.lowercase())
                },
            )
            val sync = FakeSync()
            val restored = started(sync, restoredState)
            assertEquals(RecoverStage.AfterRecovery(JOINED, needsPassphrase = true), restored.state.value.stage)
            assertEquals(0, restored.newPassphrase.text.length)

            restored.choose(AfterRecoveryChoice.NewRecoveryKey)
            advanceUntilIdle()
            assertTrue(sync.named("replaceKey").isEmpty())
            restored.newPassphrase.type(NEW_PASSPHRASE)
            restored.choose(AfterRecoveryChoice.NewRecoveryKey)
            advanceUntilIdle()
            assertEquals(listOf(NEW_PASSPHRASE), sync.named("replaceKey").single().secrets)
        }
}
