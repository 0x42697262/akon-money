package com.wineff.akonmoney.ui.feature.sync.signin

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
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
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val BACKUP = "akon-money-before-sign-in-2026-11-15.db"

class SignInViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        sync: FakeSync,
        saved: SavedStateHandle = SavedStateHandle(),
        name: String = "",
    ): SignInViewModel {
        val viewModel = SignInViewModel(saved, sync, name)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.signIn(viewModel: SignInViewModel) {
        viewModel.onNameChange(" juan ")
        viewModel.passphrase.type(GOOD_PASSPHRASE)
        advanceUntilIdle()
        viewModel.signIn()
        advanceUntilIdle()
    }

    @Test
    fun `a join downloads the account, wipes the passphrase and names the backup of the old data`() =
        runTest(dispatcher) {
            val sync = FakeSync()
            val viewModel = started(sync)
            signIn(viewModel)

            val call = sync.named("signIn").single()
            assertEquals(listOf<Any?>("juan", SignInConfirmations()), call.values)
            assertEquals(listOf(GOOD_PASSPHRASE), call.secrets)
            assertTrue(sync.heldSecrets.all { it.isWiped() })
            assertEquals(0, viewModel.passphrase.text.length)
            assertEquals(
                SignInStage.Syncing(FirstSync.Done(FirstSyncDirection.Download, Arrival.Joined(BACKUP), 5, 2)),
                viewModel.state.value.stage,
            )
        }

    @Test
    fun `a phone holding data asks before its data is replaced, then signs in with the confirmation`() =
        runTest(dispatcher) {
            val sync = FakeSync().apply { failures["signIn"] = ErrorCode.SyncSignInReplacesData }
            val viewModel = started(sync)
            signIn(viewModel)
            assertEquals(SignInDialog.ReplaceData, viewModel.state.value.dialog)
            assertEquals(GOOD_PASSPHRASE, viewModel.passphrase.text.toString())

            sync.failures.clear()
            viewModel.confirmReplace()
            advanceUntilIdle()
            assertEquals(SignInConfirmations(replaceLocalData = true), sync.named("signIn").last().values[1])
            assertNull(viewModel.state.value.dialog)
            assertIs<SignInStage.Syncing>(viewModel.state.value.stage)
        }

    @Test
    fun `an empty account asks first, then this phone's data becomes the account's with a new key`() =
        runTest(dispatcher) {
            val sync = FakeSync().apply { failures["signIn"] = ErrorCode.SyncAccountEmpty }
            val viewModel = started(sync)
            signIn(viewModel)
            assertEquals(SignInDialog.BecomeAccountData, viewModel.state.value.dialog)

            sync.failures.clear()
            sync.signInResults += SignInResult.CompletedEmptyAccount(CharArray(0))
            viewModel.confirmBecomeAccountData()
            advanceUntilIdle()
            assertEquals(SignInConfirmations(becomeAccountData = true), sync.named("signIn").last().values[1])
            assertEquals(SignInStage.Key, viewModel.state.value.stage)

            viewModel.lastGroup.type(LAST_GROUP)
            viewModel.confirmKey()
            advanceUntilIdle()
            assertEquals(
                SignInStage.Syncing(
                    FirstSync.Done(FirstSyncDirection.Upload, Arrival.CompletedEmptyAccount, 5, 2),
                ),
                viewModel.state.value.stage,
            )
        }

    @Test
    fun `a re-join reports the kept, replaced and clamped changes`() = runTest(dispatcher) {
        val sync = FakeSync().apply { signInResults += SignInResult.Rejoined(12, 1, 2) }
        val viewModel = started(sync)
        signIn(viewModel)
        val syncing = assertIs<SignInStage.Syncing>(viewModel.state.value.stage)
        assertEquals(Arrival.Rejoined(12, 1, 2), syncing.sync.arrival)
    }

    @Test
    fun `a refused passphrase offers the recovery hint, other errors do not`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["signIn"] = ErrorCode.SyncLoginFailed }
        val viewModel = started(sync)
        signIn(viewModel)
        assertEquals(SignInStage.Form(error = ErrorCode.SyncLoginFailed), viewModel.state.value.stage)
        assertTrue(viewModel.state.value.recoveryHint)

        sync.failures["signIn"] = ErrorCode.SyncDeviceLimitReached(10)
        viewModel.signIn()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.recoveryHint)
        assertEquals(SignInStage.Form(error = ErrorCode.SyncDeviceLimitReached(10)), viewModel.state.value.stage)
    }

    @Test
    fun `the account name from the route is filled in and sign in needs a passphrase`() = runTest(dispatcher) {
        val viewModel = started(FakeSync(), name = "juan")
        assertEquals("juan", viewModel.state.value.accountName)
        assertFalse(viewModel.state.value.canSignIn)
        viewModel.passphrase.type(GOOD_PASSPHRASE)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canSignIn)
    }

    @Test
    fun `process death during the download asks for the passphrase again and keeps the name`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = started(FakeSync(), saved)
        viewModel.onNameChange("juan")
        viewModel.passphrase.type(GOOD_PASSPHRASE)
        advanceUntilIdle()
        val restoredState = saved.afterProcessDeath()
        assertTrue(restoredState.keys().none { restoredState.get<Any?>(it).toString().contains(GOOD_PASSPHRASE) })

        val restored = started(FakeSync(), restoredState)
        assertEquals(SignInStage.Form(), restored.state.value.stage)
        assertEquals("juan", restored.state.value.accountName)
        assertEquals(0, restored.passphrase.text.length)
    }

    @Test
    fun `process death while an empty account's key is shown asks for a new key with the passphrase`() =
        runTest(dispatcher) {
            val saved = SavedStateHandle()
            val sync = FakeSync().apply { signInResults += SignInResult.CompletedEmptyAccount(CharArray(0)) }
            val viewModel = started(sync, saved)
            signIn(viewModel)
            assertEquals(SignInStage.Key, viewModel.state.value.stage)

            val restored = started(FakeSync(), saved.afterProcessDeath())
            assertEquals(SignInStage.KeyLost(), restored.state.value.stage)
            assertNull(restored.state.value.key)
        }

    @Test
    fun `process death after the download finishes the first sync with the same summary`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = started(FakeSync().apply { signInResults += SignInResult.Rejoined(3, 0, 0) }, saved)
        signIn(viewModel)

        val sync = FakeSync()
        val restored = started(sync, saved.afterProcessDeath())
        assertEquals(1, sync.named("syncNow").size)
        val syncing = assertIs<SignInStage.Syncing>(restored.state.value.stage)
        assertEquals(Arrival.Rejoined(3, 0, 0), syncing.sync.arrival)
    }
}
