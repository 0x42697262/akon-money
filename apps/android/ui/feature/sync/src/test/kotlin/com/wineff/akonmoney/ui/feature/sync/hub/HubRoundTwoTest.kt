package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.feature.sync.Cleared
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.status
import com.wineff.akonmoney.ui.feature.sync.type
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HubRoundTwoTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: FakeSync): SyncViewModel {
        val viewModel = SyncViewModel(SavedStateHandle(), sync, ZoneId.of("Asia/Manila"), dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a lost device's rotation is owed before the revoke, so a lost answer cannot drop it`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["revoke"] = ErrorCode.SyncNetworkFailed }
        val viewModel = started(sync)
        viewModel.openRemove("device-b")
        viewModel.setRemoveReason(RemoveReason.LostOrStolen)
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf("markOwed", "revoke"), sync.calls.map { it.name }.filter { it in OWED_CALLS })
        assertTrue(viewModel.state.value.rotationOwed)
    }

    @Test
    fun `removing a device no longer used owes nothing, even when the revoke fails`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["revoke"] = ErrorCode.SyncNetworkFailed }
        val viewModel = started(sync)
        viewModel.openRemove("device-b")
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf("revoke"), sync.calls.map { it.name }.filter { it in OWED_CALLS })
        assertFalse(viewModel.state.value.rotationOwed)
    }

    @Test
    fun `a lost device's owed rotation is recorded by the repository and outlives the screen`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["rotate"] = ErrorCode.SyncDeviceClockWrong }
        val first = started(sync)
        first.openRemove("device-b")
        first.setRemoveReason(RemoveReason.LostOrStolen)
        first.dialogPassphrase.type(GOOD_PASSPHRASE)
        first.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf("markOwed", "revoke", "rotate"), sync.calls.map { it.name }.filter { it in OWED_CALLS })

        val later = started(sync)
        assertTrue(later.state.value.rotationOwed)
        sync.failures.clear()
        later.openRotate()
        later.dialogPassphrase.type(GOOD_PASSPHRASE)
        later.confirmDialog()
        advanceUntilIdle()
        assertFalse(later.state.value.rotationOwed)
    }

    @Test
    fun `a dialog cannot be dismissed while its task runs`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val sync = FakeSync(status())
        val viewModel = started(sync)
        viewModel.openRotate()
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        sync.rotateGate = gate
        viewModel.confirmDialog()
        advanceUntilIdle()
        viewModel.dismissDialog()
        advanceUntilIdle()
        assertEquals(SyncDialog.RotateKeys, viewModel.state.value.dialog)
        gate.complete(Unit)
        advanceUntilIdle()
    }

    @Test
    fun `sync now runs once while a run is going`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val sync = FakeSync(status()).apply { syncGate = gate }
        val viewModel = started(sync)
        viewModel.syncNow()
        advanceUntilIdle()
        viewModel.syncNow()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, sync.named("syncNow").size)
    }

    @Test
    fun `two taps on sync now in the same frame start one run`() = runTest(dispatcher) {
        val gate = CompletableDeferred<Unit>()
        val sync = FakeSync(status()).apply { syncGate = gate }
        val viewModel = started(sync)
        viewModel.syncNow()
        viewModel.syncNow()
        advanceUntilIdle()
        gate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, sync.named("syncNow").size)
        viewModel.syncNow()
        advanceUntilIdle()
        assertEquals(2, sync.named("syncNow").size)
    }

    @Test
    fun `leaving the status page wipes a typed passphrase`() = runTest(dispatcher) {
        val holder =
            Cleared({
                SyncViewModel(SavedStateHandle(), FakeSync(status()), ZoneId.of("UTC"), dispatcher)
            }, SyncViewModel::class)
        holder.viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        holder.viewModel.deleteWord.type("DELETE")
        holder.clear()
        assertEquals(0, holder.viewModel.dialogPassphrase.text.length)
        assertEquals(0, holder.viewModel.deleteWord.text.length)
    }

    @Test
    fun `only the exact word confirms a deletion`() {
        listOf("DELETE", "delete", " Delete ").forEach { assertTrue(deleteConfirmed(it), it) }
        listOf("", "DELET", "DELETED", "DELETE NOW", "remove").forEach { assertFalse(deleteConfirmed(it), it) }
    }

    private companion object {
        val OWED_CALLS = setOf("revoke", "markOwed", "rotate")
    }
}
