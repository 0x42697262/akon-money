package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.LAST_GROUP
import com.wineff.akonmoney.ui.feature.sync.isWiped
import com.wineff.akonmoney.ui.feature.sync.status
import com.wineff.akonmoney.ui.feature.sync.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val MANILA: ZoneId = ZoneId.of("Asia/Manila")

class SyncViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val background = StandardTestDispatcher(dispatcher.scheduler, name = "background")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: SyncRepository, saved: SavedStateHandle = SavedStateHandle()): SyncViewModel {
        val viewModel = SyncViewModel(saved, sync, MANILA, background)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `a build without a server finishes loading without warming the meter`() = runTest(dispatcher) {
        val fake = FakeSync()
        val sync =
            object : SyncRepository by fake {
                override val configured = false

                override fun status() = flowOf(status(SyncState.NotConfigured))
            }
        assertEquals(HubPage.NotConfigured, started(sync).state.value.page)
        assertTrue(fake.named("assess").isEmpty())
    }

    @Test
    fun `each sync state has its own page`() = runTest(dispatcher) {
        val expected =
            mapOf(
                status(SyncState.NotConfigured) to HubPage.NotConfigured,
                status(SyncState.SignedOut) to HubPage.SignedOut,
                status(SyncState.IdentityUnknown) to HubPage.IdentityUnknown,
                status(SyncState.SignOutUnfinished) to HubPage.SignOutUnfinished,
                status(stoppedBy = ErrorCode.SyncAccountDeleted) to HubPage.AccountDeleted,
                status(SyncState.SignedIn) to HubPage.Account,
                status(SyncState.Resuming) to HubPage.Account,
            )
        val sync = FakeSync()
        val viewModel = started(sync)
        expected.forEach { (current, page) ->
            sync.statusFlow.value = current
            advanceUntilIdle()
            assertEquals(page, viewModel.state.value.page, current.state.name)
        }
    }

    @Test
    fun `a stop names what to do, sign in again, reset the server or read the reason`() = runTest(dispatcher) {
        val sync = FakeSync(status(stoppedBy = ErrorCode.SyncDeviceRevoked))
        val viewModel = started(sync)
        assertEquals(StopKind.SignInAgain, viewModel.state.value.stop)
        sync.statusFlow.value = status(stoppedBy = ErrorCode.SyncKeyEpochChanged)
        advanceUntilIdle()
        assertEquals(StopKind.SignInAgain, viewModel.state.value.stop)
        sync.statusFlow.value = status(stoppedBy = ErrorCode.SyncTamperSuspected(SyncTamperCheck.Rollback))
        advanceUntilIdle()
        assertEquals(StopKind.Rollback, viewModel.state.value.stop)
        sync.statusFlow.value = status(stoppedBy = ErrorCode.SyncTamperSuspected(SyncTamperCheck.Aead))
        advanceUntilIdle()
        assertEquals(StopKind.Tampered, viewModel.state.value.stop)
        assertTrue(sync.named("devices").isEmpty())
    }

    @Test
    fun `a signed-out phone warms the passphrase check once, off the main thread`() = runTest(dispatcher) {
        val sync = FakeSync(status(SyncState.SignedOut))
        started(sync)
        assertEquals(1, sync.named("assess").size)
        assertTrue(sync.assessDispatchers.single() === background)
    }

    @Test
    fun `devices load when signed in, this phone first, with local dates`() = runTest(dispatcher) {
        val viewModel = started(FakeSync(status()))
        val rows = assertIs<DevicesUi.Loaded>(viewModel.state.value.devices).rows
        assertEquals(listOf("device-a", "device-b", "device-c"), rows.map { it.id })
        assertTrue(rows.first().current)
        assertEquals(LocalDate.parse("2025-11-13"), rows[1].added)
        assertNull(rows[2].lastSeen)
    }

    @Test
    fun `a device list that cannot load shows its code and loads again on request`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["devices"] = ErrorCode.SyncNetworkFailed }
        val viewModel = started(sync)
        assertEquals(DevicesUi.Failed(ErrorCode.SyncNetworkFailed), viewModel.state.value.devices)
        sync.failures.clear()
        viewModel.reloadDevices()
        advanceUntilIdle()
        assertIs<DevicesUi.Loaded>(viewModel.state.value.devices)
    }

    @Test
    fun `sync now reports what moved`() = runTest(dispatcher) {
        val viewModel = started(FakeSync(status()))
        viewModel.events.test {
            viewModel.syncNow()
            advanceUntilIdle()
            assertEquals(HubEvent.Notice(HubNotice.Synced(5, 2)), awaitItem())
        }
    }

    @Test
    fun `removing a device no longer used asks for the passphrase and does not rotate`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        viewModel.openRemove("device-b")
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertTrue(sync.named("revoke").isEmpty())

        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        val revoke = sync.named("revoke").single()
        assertEquals(listOf(GOOD_PASSPHRASE), revoke.secrets)
        assertEquals(listOf<Any?>("device-b"), revoke.values)
        assertTrue(sync.named("rotate").isEmpty())
        assertNull(viewModel.state.value.dialog)
        assertEquals(0, viewModel.dialogPassphrase.text.length)
        assertTrue(sync.heldSecrets.all { it.isWiped() })
        assertEquals(2, sync.named("devices").size)
    }

    @Test
    fun `a lost or stolen device is removed, then keys rotate and the new key is shown`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        viewModel.openRemove("device-b")
        viewModel.setRemoveReason(RemoveReason.LostOrStolen)
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf("revoke", "rotate"), sync.calls.map { it.name }.filter { it == "revoke" || it == "rotate" })
        assertEquals(listOf(GOOD_PASSPHRASE), sync.named("rotate").single().secrets)
        assertNotNull(viewModel.state.value.key)
        assertFalse(viewModel.state.value.rotationOwed)
        assertNull(viewModel.state.value.dialog)
    }

    @Test
    fun `a rotation that fails after a removal keeps offering it until it works`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["rotate"] = ErrorCode.SyncDeviceClockWrong }
        val saved = SavedStateHandle()
        val viewModel = started(sync, saved)
        viewModel.openRemove("device-b")
        viewModel.setRemoveReason(RemoveReason.LostOrStolen)
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertTrue(viewModel.state.value.rotationOwed)
        assertEquals(SyncDialog.RotateKeys, viewModel.state.value.dialog)
        assertEquals(ErrorCode.SyncDeviceClockWrong, viewModel.state.value.dialogError)

        val restored = started(sync, saved.afterProcessDeath())
        assertTrue(restored.state.value.rotationOwed)
        assertEquals(0, restored.dialogPassphrase.text.length)

        sync.failures.clear()
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.rotationOwed)
        assertNotNull(viewModel.state.value.key)
    }

    @Test
    fun `a new recovery key is shown once and confirmed by its last group`() = runTest(dispatcher) {
        val sync = FakeSync(status(notice = RecoveryKeyNotice.ReplaceUnconfirmed))
        val viewModel = started(sync)
        assertTrue(viewModel.state.value.keyNotice)
        viewModel.openReplaceKey()
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf(GOOD_PASSPHRASE), sync.named("replaceKey").single().secrets)
        assertNotNull(viewModel.state.value.key)

        viewModel.events.test {
            viewModel.lastGroup.type(LAST_GROUP)
            viewModel.confirmKey()
            advanceUntilIdle()
            assertEquals(HubEvent.Notice(HubNotice.KeyConfirmed), awaitItem())
        }
        assertNull(viewModel.state.value.key)
        assertTrue(sync.shownKeys.single().isWiped())
    }

    @Test
    fun `leaving a new key unconfirmed forgets it`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        viewModel.openRotate()
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        viewModel.leaveKey()
        advanceUntilIdle()
        assertEquals(1, sync.named("forgetKey").size)
        assertNull(viewModel.state.value.key)
        assertTrue(sync.shownKeys.single().isWiped())
    }

    @Test
    fun `sign-out warns about unsynced changes and only then discards them`() = runTest(dispatcher) {
        val sync = FakeSync(status(unpushed = 3))
        val viewModel = started(sync)
        viewModel.openSignOut()
        advanceUntilIdle()
        assertEquals(SyncDialog.SignOut(discard = true), viewModel.state.value.dialog)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf<Any?>(true), sync.named("signOut").single().values)

        val clean = FakeSync(status()).apply { failures["signOut"] = ErrorCode.SyncNetworkFailed }
        val other = started(clean)
        other.openSignOut()
        other.confirmDialog()
        advanceUntilIdle()
        assertEquals(listOf<Any?>(false), clean.named("signOut").single().values)
        assertEquals(SyncDialog.SignOut(discard = true), other.state.value.dialog)
        assertEquals(ErrorCode.SyncNetworkFailed, other.state.value.dialogError)
    }

    @Test
    fun `deleting the account needs the typed word and the passphrase`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        viewModel.openDelete()
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        assertTrue(sync.named("delete").isEmpty())

        viewModel.deleteWord.type("delete ")
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.confirmDialog()
            advanceUntilIdle()
            assertEquals(HubEvent.Notice(HubNotice.AccountDeleted), awaitItem())
        }
        assertEquals(listOf(GOOD_PASSPHRASE), sync.named("delete").single().secrets)
    }

    @Test
    fun `an unfinished sign-out finishes and a deleted account keeps the data by signing out`() = runTest(dispatcher) {
        val sync = FakeSync(status(SyncState.SignOutUnfinished))
        val viewModel = started(sync)
        viewModel.finishSignOut()
        advanceUntilIdle()
        viewModel.keepDataAfterDeletion()
        advanceUntilIdle()
        assertEquals(listOf<List<Any?>>(listOf(false), listOf(true)), sync.named("signOut").map { it.values })
    }

    @Test
    fun `process death restores the open dialog and its reason but never the passphrase or a key`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val viewModel = started(FakeSync(status()), saved)
            viewModel.openRemove("device-b")
            viewModel.setRemoveReason(RemoveReason.LostOrStolen)
            viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
            advanceUntilIdle()
            val restoredState = saved.afterProcessDeath()
            assertTrue(restoredState.keys().none { restoredState.get<Any?>(it).toString().contains(GOOD_PASSPHRASE) })

            val restored = started(FakeSync(status()), restoredState)
            assertEquals(SyncDialog.RemoveDevice("device-b", RemoveReason.LostOrStolen), restored.state.value.dialog)
            assertEquals(0, restored.dialogPassphrase.text.length)
            assertNull(restored.state.value.key)
        }
}
