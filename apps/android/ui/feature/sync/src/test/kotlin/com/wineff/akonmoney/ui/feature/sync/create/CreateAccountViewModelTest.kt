package com.wineff.akonmoney.ui.feature.sync.create

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.ui.core.testing.afterProcessDeath
import com.wineff.akonmoney.ui.feature.sync.Cleared
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.GOOD_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.KEY
import com.wineff.akonmoney.ui.feature.sync.LAST_GROUP
import com.wineff.akonmoney.ui.feature.sync.WEAK_PASSPHRASE
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.KeyStep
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CreateAccountViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val background = StandardTestDispatcher(dispatcher.scheduler, name = "background")

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun TestScope.started(
        sync: FakeSync,
        saved: SavedStateHandle = SavedStateHandle(),
    ): CreateAccountViewModel {
        val viewModel = CreateAccountViewModel(saved, sync, background)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun TestScope.fill(viewModel: CreateAccountViewModel, passphrase: String = GOOD_PASSPHRASE) {
        viewModel.onNameChange(" juan ")
        viewModel.passphrase.type(passphrase)
        viewModel.confirmation.type(passphrase)
        advanceUntilIdle()
    }

    @Test
    fun `the meter assesses the typed passphrase with the account name on the background dispatcher`() =
        runTest(dispatcher) {
            val sync = FakeSync()
            val viewModel = started(sync)
            viewModel.onNameChange("juan")
            viewModel.passphrase.type(GOOD_PASSPHRASE)
            advanceUntilIdle()

            val meter = viewModel.state.value.meter
            assertEquals(PassphraseStrength.Strong, meter.assessment?.strength)
            assertEquals(GOOD_PASSPHRASE.length, meter.codePoints)
            val assessed = sync.named("assess").last()
            assertEquals(listOf(GOOD_PASSPHRASE), assessed.secrets)
            assertEquals(listOf<Any?>("juan"), assessed.values)
            assertTrue(sync.assessDispatchers.isNotEmpty() && sync.assessDispatchers.all { it === background })
            assertTrue(sync.heldSecrets.all { it.isWiped() })
        }

    @Test
    fun `create stays off until the name, an accepted passphrase and a matching confirmation are there`() =
        runTest(dispatcher) {
            val viewModel = started(FakeSync())
            assertFalse(viewModel.state.value.canCreate)
            fill(viewModel, WEAK_PASSPHRASE)
            assertFalse(viewModel.state.value.canCreate)
            fill(viewModel)
            assertTrue(viewModel.state.value.canCreate)
            viewModel.confirmation.type(GOOD_PASSPHRASE + "x")
            advanceUntilIdle()
            assertTrue(viewModel.state.value.mismatch)
            assertFalse(viewModel.state.value.canCreate)
        }

    @Test
    fun `create signs up with the trimmed name, wipes the passphrase and shows the recovery key`() =
        runTest(dispatcher) {
            val sync = FakeSync()
            val viewModel = started(sync)
            fill(viewModel)
            viewModel.create()
            advanceUntilIdle()

            val signUp = sync.named("signUp").single()
            assertEquals(listOf<Any?>("juan"), signUp.values)
            assertEquals(listOf(GOOD_PASSPHRASE), signUp.secrets)
            assertTrue(sync.heldSecrets.all { it.isWiped() })
            assertEquals(0, viewModel.passphrase.text.length)
            assertEquals(0, viewModel.confirmation.text.length)
            assertEquals(CreateStage.Key, viewModel.state.value.stage)
            assertEquals(KEY.split("-"), viewModel.state.value.key?.key?.groups())
        }

    @Test
    fun `the last group is typed back, a wrong one is refused, then the first upload runs`() = runTest(dispatcher) {
        val sync = FakeSync()
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.create()
        advanceUntilIdle()
        viewModel.keyStored()
        advanceUntilIdle()
        assertEquals(KeyStep.Confirm, viewModel.state.value.key?.step)

        viewModel.lastGroup.type("AAAAA")
        viewModel.confirmKey()
        advanceUntilIdle()
        assertEquals(ErrorCode.SyncRecoveryKeyLastGroupWrong, viewModel.state.value.key?.error)

        viewModel.lastGroup.type(LAST_GROUP)
        viewModel.confirmKey()
        advanceUntilIdle()

        assertTrue(sync.shownKeys.single().isWiped())
        assertNull(viewModel.state.value.key)
        assertEquals(
            CreateStage.Syncing(FirstSync.Done(FirstSyncDirection.Upload, Arrival.Created, 5, 2)),
            viewModel.state.value.stage,
        )
    }

    @Test
    fun `a first sync that fails says why and can run again`() = runTest(dispatcher) {
        val sync = FakeSync().apply { syncResult = SyncActivity.Failed(ErrorCode.SyncNetworkFailed) }
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.create()
        advanceUntilIdle()
        viewModel.lastGroup.type(LAST_GROUP)
        viewModel.confirmKey()
        advanceUntilIdle()
        val failed = assertIs<CreateStage.Syncing>(viewModel.state.value.stage).sync
        assertEquals(ErrorCode.SyncNetworkFailed, assertIs<FirstSync.Failed>(failed).code)

        sync.syncResult = SyncActivity.Done(0, 7)
        viewModel.retrySync()
        advanceUntilIdle()
        assertIs<FirstSync.Done>(assertIs<CreateStage.Syncing>(viewModel.state.value.stage).sync)
    }

    @Test
    fun `an account created earlier asks to sign in and a taken name is the name's error`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["signUp"] = ErrorCode.SyncAlreadyRegistered }
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.create()
        advanceUntilIdle()
        assertEquals(CreateStage.Form(error = ErrorCode.SyncAlreadyRegistered), viewModel.state.value.stage)
        assertEquals(GOOD_PASSPHRASE, viewModel.passphrase.text.toString())

        sync.failures["signUp"] = ErrorCode.SyncAccountNameTaken
        viewModel.onNameChange("juan.delacruz")
        advanceUntilIdle()
        viewModel.create()
        advanceUntilIdle()
        assertEquals(CreateStage.Form(error = ErrorCode.SyncAccountNameTaken), viewModel.state.value.stage)
    }

    @Test
    fun `a value too large to sync names it and a setting can be removed after a backup`() = runTest(dispatcher) {
        val sync = FakeSync().apply { failures["signUp"] = ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting) }
        val viewModel = started(sync)
        fill(viewModel)
        viewModel.create()
        advanceUntilIdle()
        val dialog = assertNotNull(viewModel.state.value.oversized)
        assertEquals("akon-money:big:v1", dialog.values.single().settingKey)

        viewModel.askRemoveSetting("akon-money:big:v1")
        viewModel.events.test {
            viewModel.removeSetting("akon-money:big:v1")
            advanceUntilIdle()
            assertEquals(CreateEvent.SettingRemoved("akon-money-before-sign-up-2026-11-15.db"), awaitItem())
        }
        assertNull(viewModel.state.value.oversized)
        assertEquals(listOf<Any?>("akon-money:big:v1"), sync.named("removeSetting").single().values)
    }

    @Test
    fun `after process death the key is not restored and a new one needs the passphrase again`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = started(FakeSync(), saved)
        fill(first)
        first.create()
        advanceUntilIdle()
        val restoredState = saved.afterProcessDeath()
        assertTrue(
            restoredState.keys().none { key ->
                restoredState.get<Any?>(key).toString().contains(GOOD_PASSPHRASE)
            },
        )
        assertTrue(
            restoredState.keys().none { key ->
                restoredState.get<Any?>(key).toString().contains(LAST_GROUP)
            },
        )

        val sync = FakeSync()
        val restored = started(sync, restoredState)
        assertEquals(CreateStage.KeyLost(), restored.state.value.stage)
        assertNull(restored.state.value.key)
        assertEquals(0, restored.passphrase.text.length)
        assertEquals("juan", restored.state.value.accountName.trim())

        restored.passphrase.type(GOOD_PASSPHRASE)
        restored.makeNewKey()
        advanceUntilIdle()
        assertEquals(listOf(GOOD_PASSPHRASE), sync.named("replaceKey").single().secrets)
        assertEquals(CreateStage.Key, restored.state.value.stage)
        assertTrue(sync.heldSecrets.all { it.isWiped() })
    }

    @Test
    fun `after process death past the key the first upload runs again`() = runTest(dispatcher) {
        val saved = SavedStateHandle()
        val first = started(FakeSync(), saved)
        fill(first)
        first.create()
        advanceUntilIdle()
        first.lastGroup.type(LAST_GROUP)
        first.confirmKey()
        advanceUntilIdle()

        val sync = FakeSync()
        val restored = started(sync, saved.afterProcessDeath())
        assertEquals(1, sync.named("syncNow").size)
        assertIs<FirstSync.Done>(assertIs<CreateStage.Syncing>(restored.state.value.stage).sync)
    }

    @Test
    fun `leaving the key unconfirmed forgets it, and clearing the screen wipes what is left`() = runTest(dispatcher) {
        val sync = FakeSync()
        val holder =
            Cleared({ CreateAccountViewModel(SavedStateHandle(), sync, background) }, CreateAccountViewModel::class)
        val viewModel = holder.viewModel
        backgroundScope.launch { viewModel.state.collect {} }
        fill(viewModel)
        viewModel.create()
        advanceUntilIdle()
        viewModel.events.test {
            viewModel.leaveKey()
            advanceUntilIdle()
            assertEquals(CreateEvent.Finished, awaitItem())
        }
        assertEquals(1, sync.named("forgetKey").size)
        assertTrue(sync.shownKeys.single().isWiped())

        viewModel.passphrase.type(GOOD_PASSPHRASE)
        holder.clear()
        assertEquals(0, viewModel.passphrase.text.length)
    }
}
