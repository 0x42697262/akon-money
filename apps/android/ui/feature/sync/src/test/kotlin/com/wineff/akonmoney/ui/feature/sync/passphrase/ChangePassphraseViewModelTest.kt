package com.wineff.akonmoney.ui.feature.sync.passphrase

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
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

class ChangePassphraseViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        sync: FakeSync,
        saved: SavedStateHandle = SavedStateHandle(),
    ): ChangePassphraseViewModel {
        val viewModel = ChangePassphraseViewModel(saved, sync, dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.fill(viewModel: ChangePassphraseViewModel) {
        viewModel.current.type(GOOD_PASSPHRASE)
        viewModel.passphrase.type(NEW_PASSPHRASE)
        viewModel.confirmation.type(NEW_PASSPHRASE)
        advanceUntilIdle()
    }

    @Test
    fun `a change sends both passphrases and the sign-out choice, then wipes every field`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.setSignOutOthers(true)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.canSave)
        viewModel.events.test {
            viewModel.save()
            advanceUntilIdle()
            assertEquals(ChangePassphraseEvent.Changed(signedOutOthers = true), awaitItem())
        }
        val call = sync.named("changePassphrase").single()
        assertEquals(listOf(GOOD_PASSPHRASE, NEW_PASSPHRASE), call.secrets)
        assertEquals(listOf<Any?>(true), call.values)
        assertTrue(sync.heldSecrets.all { it.isWiped() })
        assertEquals(
            0,
            viewModel.current.text.length + viewModel.passphrase.text.length + viewModel.confirmation.text.length,
        )
    }

    @Test
    fun `other devices stay signed in by default`() = runTest(dispatcher) {
        val sync = FakeSync(status())
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.save()
        advanceUntilIdle()
        assertEquals(listOf<Any?>(false), sync.named("changePassphrase").single().values)
    }

    @Test
    fun `a wrong current passphrase is that field's error and an unchanged one is the new field's`() =
        runTest(dispatcher) {
            val sync = FakeSync(status()).apply { failures["changePassphrase"] = ErrorCode.SyncLoginFailed }
            val viewModel = started(sync)
            fill(viewModel)
            viewModel.save()
            advanceUntilIdle()
            assertEquals(PassphraseField.Current, viewModel.state.value.errorField)
            assertEquals(GOOD_PASSPHRASE, viewModel.current.text.toString())

            sync.failures["changePassphrase"] = ErrorCode.SyncPassphraseUnchanged
            viewModel.save()
            advanceUntilIdle()
            assertEquals(PassphraseField.New, viewModel.state.value.errorField)
        }

    @Test
    fun `save stays off while the new passphrase is refused or the confirmation differs`() = runTest(dispatcher) {
        val viewModel = started(FakeSync(status()))
        viewModel.current.type(GOOD_PASSPHRASE)
        viewModel.passphrase.type("short")
        viewModel.confirmation.type("short")
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canSave)
        viewModel.passphrase.type(NEW_PASSPHRASE)
        viewModel.confirmation.type(NEW_PASSPHRASE.uppercase())
        advanceUntilIdle()
        assertTrue(viewModel.state.value.mismatch)
        assertFalse(viewModel.state.value.canSave)
    }

    @Test
    fun `process death keeps the sign-out choice and asks for every passphrase again`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val viewModel = started(FakeSync(status()), saved)
        fill(viewModel)
        viewModel.setSignOutOthers(true)
        val restoredState = saved.afterProcessDeath()
        assertTrue(restoredState.keys().none { restoredState.get<Any?>(it).toString().contains(NEW_PASSPHRASE) })

        val restored = started(FakeSync(status()), restoredState)
        assertTrue(restored.state.value.signOutOthers)
        assertEquals(0, restored.current.text.length + restored.passphrase.text.length)
        assertFalse(restored.state.value.canSave)
    }
}
