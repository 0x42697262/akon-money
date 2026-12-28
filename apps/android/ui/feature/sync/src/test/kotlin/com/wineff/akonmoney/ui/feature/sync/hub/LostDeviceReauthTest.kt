package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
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
import java.time.ZoneId
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LostDeviceReauthTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.removedAsLost(sync: FakeSync): SyncViewModel {
        val viewModel = SyncViewModel(SavedStateHandle(), sync, ZoneId.of("Asia/Manila"), dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        viewModel.openRemove("device-b")
        viewModel.setRemoveReason(RemoveReason.LostOrStolen)
        viewModel.dialogPassphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmDialog()
        advanceUntilIdle()
        return viewModel
    }

    private fun FakeSync.owedCalls() = calls.map { it.name }.filter { it in OWED_CALLS }

    @Test
    fun `a lost device's removal refused for a wrong passphrase owes no rotation`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["revoke"] = ErrorCode.SyncLoginFailed }
        val viewModel = removedAsLost(sync)
        assertEquals(listOf("markOwed", "revoke", "clearOwed"), sync.owedCalls())
        assertFalse(viewModel.state.value.rotationOwed)
        assertEquals(ErrorCode.SyncLoginFailed, viewModel.state.value.dialogError)
    }

    @Test
    fun `a lost device's removal that needs a fresh sign-in owes no rotation`() = runTest(dispatcher) {
        val sync = FakeSync(status()).apply { failures["revoke"] = ErrorCode.SyncReauthRequired }
        val viewModel = removedAsLost(sync)
        assertEquals(listOf("markOwed", "revoke", "clearOwed"), sync.owedCalls())
        assertFalse(viewModel.state.value.rotationOwed)
    }

    @Test
    fun `a rotation owed before stays owed when a later lost device's removal is refused`() = runTest(dispatcher) {
        val sync = FakeSync(status(rotationOwed = true)).apply { failures["revoke"] = ErrorCode.SyncLoginFailed }
        val viewModel = removedAsLost(sync)
        assertEquals(listOf("markOwed", "revoke"), sync.owedCalls())
        assertTrue(viewModel.state.value.rotationOwed)
    }

    private companion object {
        val OWED_CALLS = setOf("revoke", "markOwed", "rotate", "clearOwed")
    }
}
