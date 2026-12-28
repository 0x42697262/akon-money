package com.wineff.akonmoney.ui.feature.sync.create

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.Cleared
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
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
import kotlin.test.assertTrue

private const val INVITE = "ABCDE-FGHJK-MNPQR-STVWX"

class CreateInviteViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        sync: FakeSync,
        saved: SavedStateHandle = SavedStateHandle(),
    ): CreateAccountViewModel {
        val viewModel = CreateAccountViewModel(saved, sync, dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.onNameChange("juan")
        viewModel.passphrase.type(GOOD_PASSPHRASE)
        viewModel.confirmation.type(GOOD_PASSPHRASE)
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `the typed invite code reaches sign-up beside the passphrase and is wiped after the call`() =
        runTest(dispatcher) {
            val sync = FakeSync()
            val saved = SavedStateHandle()
            val viewModel = started(sync, saved)
            viewModel.invite.type(INVITE)
            viewModel.create()
            advanceUntilIdle()

            assertEquals(listOf(INVITE), sync.invites)
            assertEquals(listOf(GOOD_PASSPHRASE), sync.named("signUp").single().secrets)
            assertTrue(sync.heldInvites.all { it.isWiped() })
            assertEquals(0, viewModel.invite.text.length)
            assertEquals(CreateStage.Key, viewModel.state.value.stage)
            val restored = saved.afterProcessDeath()
            assertTrue(restored.keys().none { key -> restored.get<Any?>(key).toString().contains(INVITE) })
        }

    @Test
    fun `a refused invite code is kept to fix, its copy is wiped and it is the invite's error`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["signUp"] = ErrorCode.SyncInviteInvalid }
        val viewModel = started(sync)
        viewModel.invite.type(INVITE)
        viewModel.create()
        advanceUntilIdle()

        assertEquals(CreateStage.Form(error = ErrorCode.SyncInviteInvalid), viewModel.state.value.stage)
        assertEquals(listOf(INVITE), sync.invites)
        assertTrue(sync.heldInvites.all { it.isWiped() })
        assertEquals(INVITE, viewModel.invite.text.toString())
        assertTrue(viewModel.state.value.canCreate)
    }

    @Test
    fun `leaving the screen wipes a typed invite code`() = runTest(dispatcher) {
        val holder =
            Cleared({
                CreateAccountViewModel(SavedStateHandle(), FakeSync(), dispatcher)
            }, CreateAccountViewModel::class)
        holder.viewModel.invite.type(INVITE)
        holder.clear()
        assertEquals(0, holder.viewModel.invite.text.length)
    }
}
