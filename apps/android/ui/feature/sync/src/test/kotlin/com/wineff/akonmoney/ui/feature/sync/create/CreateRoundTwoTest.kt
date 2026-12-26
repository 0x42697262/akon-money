package com.wineff.akonmoney.ui.feature.sync.create

import androidx.lifecycle.SavedStateHandle
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.SettingScreen
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.type
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val RETIRED = "akon-money:metrics:impulse-cats:v1"
private const val LIVE = "akon-money.categories"
private const val MAX_LENGTH = 1024L

class CreateRoundTwoTest {
    private val dispatcher = StandardTestDispatcher()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(sync: FakeSync): CreateAccountViewModel {
        val viewModel = CreateAccountViewModel(SavedStateHandle(), sync, dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        viewModel.onNameChange("juan")
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.typed(viewModel: CreateAccountViewModel, passphrase: String) {
        viewModel.passphrase.type(passphrase)
        viewModel.confirmation.type(passphrase)
        advanceUntilIdle()
    }

    private fun graded(strength: PassphraseStrength, log10: Double) =
        { _: String -> PassphraseAssessment(null, strength, log10, 1.0) }

    @Test
    fun `a Fair passphrase is accepted and a Weak one is not, even without a refusal code`() = runTest(dispatcher) {
        val sync = FakeSync().apply { assessment = graded(PassphraseStrength.Fair, 10.0) }
        val viewModel = started(sync)
        typed(viewModel, GOOD_PASSPHRASE)
        assertTrue(viewModel.state.value.canCreate)

        sync.assessment = graded(PassphraseStrength.Weak, 9.99)
        typed(viewModel, GOOD_PASSPHRASE + " x")
        assertFalse(viewModel.state.value.canCreate)
    }

    @Test
    fun `a refused passphrase is not accepted, however strong it is graded`() = runTest(dispatcher) {
        val sync =
            FakeSync().apply {
                assessment =
                    {
                        PassphraseAssessment(
                            ErrorCode.SyncPassphraseTooLong(MAX_LENGTH),
                            PassphraseStrength.Strong,
                            30.0,
                            1.0,
                        )
                    }
            }
        val viewModel = started(sync)
        typed(viewModel, GOOD_PASSPHRASE)
        assertFalse(viewModel.state.value.canCreate)
    }

    @Test
    fun `a newer passphrase is not accepted on the strength of the one before it`() = runTest(dispatcher) {
        val viewModel = started(FakeSync())
        typed(viewModel, GOOD_PASSPHRASE)
        assertTrue(viewModel.state.value.canCreate)

        viewModel.passphrase.type("lantern orbit pickle eighteen")
        viewModel.confirmation.type("lantern orbit pickle eighteen")
        runCurrent()
        assertFalse(viewModel.state.value.canCreate)
    }

    @Test
    fun `an account created earlier turns Create off and offers Sign in`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["signUp"] = ErrorCode.SyncAlreadyRegistered }
        val viewModel = started(sync)
        typed(viewModel, GOOD_PASSPHRASE)
        viewModel.create()
        advanceUntilIdle()
        assertFalse(viewModel.state.value.canCreate)
    }

    @Test
    fun `only a retired setting can be removed, and only after a confirmation`() = runTest(dispatcher) {
        val sync =
            FakeSync().apply {
                failures["signUp"] = ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting)
                oversized =
                    listOf(
                        OversizedValue(SyncEntityKind.Setting, RETIRED, removable = true),
                        OversizedValue(SyncEntityKind.Setting, LIVE, screen = SettingScreen.Tags),
                    )
            }
        val viewModel = started(sync)
        typed(viewModel, GOOD_PASSPHRASE)
        viewModel.create()
        advanceUntilIdle()

        viewModel.removeSetting(RETIRED)
        viewModel.askRemoveSetting(LIVE)
        viewModel.removeSetting(LIVE)
        advanceUntilIdle()
        assertTrue(sync.named("removeSetting").isEmpty())
        assertNull(viewModel.state.value.oversized?.confirming)

        viewModel.askRemoveSetting(RETIRED)
        advanceUntilIdle()
        assertEquals(RETIRED, viewModel.state.value.oversized?.confirming)
        viewModel.removeSetting(RETIRED)
        advanceUntilIdle()
        assertEquals(listOf<Any?>(RETIRED), sync.named("removeSetting").single().values)
    }
}
