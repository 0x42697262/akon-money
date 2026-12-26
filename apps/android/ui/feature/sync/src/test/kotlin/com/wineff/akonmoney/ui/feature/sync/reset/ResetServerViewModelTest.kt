package com.wineff.akonmoney.ui.feature.sync.reset

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.KEY
import com.wineff.akonmoney.ui.feature.sync.LAST_GROUP
import com.wineff.akonmoney.ui.feature.sync.isWiped
import com.wineff.akonmoney.ui.feature.sync.status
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val NEW_PASSPHRASE = "mango river jeepney window"

class ResetServerViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val rolledBack = status(stoppedBy = ErrorCode.SyncTamperSuspected(SyncTamperCheck.Rollback))

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: FakeSync, saved: SavedStateHandle = SavedStateHandle()): ResetServerViewModel {
        val viewModel = ResetServerViewModel(saved, sync, dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.fill(viewModel: ResetServerViewModel, credential: String = GOOD_PASSPHRASE) {
        viewModel.credential.type(credential)
        viewModel.passphrase.type(NEW_PASSPHRASE)
        viewModel.confirmation.type(NEW_PASSPHRASE)
        advanceUntilIdle()
    }

    @Test
    fun `a reset with the passphrase sends both, shows the new key and finishes once it is confirmed`() =
        runTest(dispatcher) {
            val sync = FakeSync(rolledBack)
            val viewModel = started(sync)
            fill(viewModel)
            viewModel.reset()
            advanceUntilIdle()
            val call = sync.named("reset").single()
            assertEquals(listOf(GOOD_PASSPHRASE, NEW_PASSPHRASE), call.secrets)
            assertEquals(listOf<Any?>(false), call.values)
            assertTrue(sync.heldSecrets.all { it.isWiped() })
            assertEquals(ResetStage.Key, viewModel.state.value.stage)

            viewModel.events.test {
                viewModel.lastGroup.type(LAST_GROUP)
                viewModel.confirmKey()
                advanceUntilIdle()
                assertEquals(ResetEvent.Finished, awaitItem())
            }
            assertTrue(sync.shownKeys.single().isWiped())
        }

    @Test
    fun `keeping the passphrase used to log in needs its own confirmation`() = runTest(dispatcher) {
        val sync = FakeSync(rolledBack).apply { failures["reset"] = ErrorCode.SyncResetKeepNeedsConfirmation }
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.reset()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.confirmKeep)

        sync.failures.clear()
        viewModel.keepPassphrase()
        advanceUntilIdle()
        assertEquals(listOf<Any?>(true), sync.named("reset").last().values)
        assertFalse(viewModel.state.value.confirmKeep)
    }

    @Test
    fun `a reused old passphrase is refused with its reason`() = runTest(dispatcher) {
        val sync = FakeSync(rolledBack).apply { failures["reset"] = ErrorCode.SyncResetPassphraseReused }
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.reset()
        advanceUntilIdle()
        assertEquals(ResetStage.Form(error = ErrorCode.SyncResetPassphraseReused), viewModel.state.value.stage)
    }

    @Test
    fun `a reset with the recovery key uses the recovery-key reset`() = runTest(dispatcher) {
        val sync = FakeSync(rolledBack)
        val viewModel = started(sync)
        viewModel.setMethod(ResetMethod.RecoveryKey)
        fill(viewModel, KEY)
        viewModel.reset()
        advanceUntilIdle()
        assertEquals(listOf(KEY, NEW_PASSPHRASE), sync.named("resetWithKey").single().secrets)
        assertTrue(sync.named("reset").isEmpty())
    }

    @Test
    fun `process death keeps the chosen method but no secret`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = started(FakeSync(rolledBack), saved)
        viewModel.setMethod(ResetMethod.RecoveryKey)
        fill(viewModel, KEY)
        val restoredState = saved.afterProcessDeath()
        assertTrue(
            restoredState.keys().none { key ->
                val value = restoredState.get<Any?>(key).toString()
                value.contains(KEY) || value.contains(NEW_PASSPHRASE)
            },
        )
        val restored = started(FakeSync(rolledBack), restoredState)
        assertEquals(ResetMethod.RecoveryKey, restored.state.value.method)
        assertEquals(0, restored.credential.text.length)
        assertFalse(restored.state.value.canReset)
    }
}
