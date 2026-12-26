package com.wineff.akonmoney.ui.feature.sync

import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseViewModel
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverViewModel
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerViewModel
import com.wineff.akonmoney.ui.feature.sync.signin.SignInViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

class WipeOnLeaveTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun assertWipedOnLeave(fields: List<TextFieldState>, clear: () -> Unit) {
        fields.forEach { it.type(GOOD_PASSPHRASE) }
        clear()
        assertEquals(List(fields.size) { 0 }, fields.map { it.text.length })
    }

    @Test
    fun `leaving sign-in wipes the passphrase and the typed group`() = runTest(dispatcher) {
        val holder = Cleared({ SignInViewModel(SavedStateHandle(), FakeSync(), "juan") }, SignInViewModel::class)
        assertWipedOnLeave(listOf(holder.viewModel.passphrase, holder.viewModel.lastGroup), holder::clear)
    }

    @Test
    fun `leaving recovery wipes the key, both passphrases and the typed group`() = runTest(dispatcher) {
        val holder =
            Cleared({ RecoverViewModel(SavedStateHandle(), FakeSync(), "juan", dispatcher) }, RecoverViewModel::class)
        val viewModel = holder.viewModel
        assertWipedOnLeave(
            listOf(viewModel.recoveryKey, viewModel.newPassphrase, viewModel.confirmation, viewModel.lastGroup),
            holder::clear,
        )
    }

    @Test
    fun `leaving a reset wipes the credential, both passphrases and the typed group`() = runTest(dispatcher) {
        val holder =
            Cleared({
                ResetServerViewModel(SavedStateHandle(), FakeSync(status()), dispatcher)
            }, ResetServerViewModel::class)
        val viewModel = holder.viewModel
        assertWipedOnLeave(
            listOf(viewModel.credential, viewModel.passphrase, viewModel.confirmation, viewModel.lastGroup),
            holder::clear,
        )
    }

    @Test
    fun `leaving a passphrase change wipes all three fields`() = runTest(dispatcher) {
        val holder =
            Cleared(
                { ChangePassphraseViewModel(SavedStateHandle(), FakeSync(status()), dispatcher) },
                ChangePassphraseViewModel::class,
            )
        val viewModel = holder.viewModel
        assertWipedOnLeave(listOf(viewModel.current, viewModel.passphrase, viewModel.confirmation), holder::clear)
    }
}
