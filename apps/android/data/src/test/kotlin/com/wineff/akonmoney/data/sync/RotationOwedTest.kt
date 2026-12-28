package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.SettingScreen
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.ffi.OversizedValueOut
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import com.wineff.akonmoney.ffi.EntityKind as FfiEntityKind

private class Account {
    var keyEpoch: UInt = 1u
}

private class RotatingClient(private val account: Account) : SyncClientInterface by UnusedClient {
    override fun status(): SyncStatusOut =
        SyncStatusOut(SyncStateOut.SIGNED_IN, 0uL, account.keyEpoch, 0uL, RecoveryKeyNoticeOut.NONE, "juan", null)

    override fun rotateKeys(passphrase: ByteArray): ByteArray {
        account.keyEpoch += 1u
        return "ABCDE-FGHJK".toByteArray()
    }

    override fun resetServer(loginPassphrase: ByteArray, newPassphrase: ByteArray, keepConfirmed: Boolean): ByteArray {
        account.keyEpoch += 1u
        return "ABCDE-FGHJK".toByteArray()
    }

    override fun signOut(discardUnpushed: Boolean) = Unit

    override fun oversizedValues(): List<OversizedValueOut> = listOf(
        OversizedValueOut(FfiEntityKind.SETTING, "akon-money:metrics:impulse-cats:v1", removable = true),
        OversizedValueOut(FfiEntityKind.SETTING, "akon-money.categories", removable = false),
        OversizedValueOut(FfiEntityKind.SETTING, "akon-money:impulse:settings:v1", removable = false),
        OversizedValueOut(FfiEntityKind.SETTING, "akon-money:week-start:v1", removable = false),
        OversizedValueOut(FfiEntityKind.SETTING, "akon-money:from-a-newer-app:v9", removable = false),
        OversizedValueOut(FfiEntityKind.EXPENSE, null, removable = false),
    )
}

class RotationOwedTest {
    private val root: File = Files.createTempDirectory("akon-rotation-owed").toFile()
    private val dispatcher = StandardTestDispatcher()
    private val account = Account()
    private val record = File(root, "rotation-owed")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun repository(): SyncRepository = SyncRepositoryImpl(
        fakeRunner(FakeStore(), dispatcher),
        true,
        { RotatingClient(account) },
        UnusedScheduling,
        ::emptyList,
        rotationOwed = RotationOwedRecord(record),
    )

    @Test
    fun `an owed rotation survives a new process and ends only when keys rotate`() = runTest(dispatcher) {
        val first = repository()
        assertFalse(first.status().first().rotationOwed)
        first.markRotationOwed()
        assertTrue(first.status().first().rotationOwed)

        val afterProcessDeath = repository()
        assertTrue(afterProcessDeath.status().first().rotationOwed)
        afterProcessDeath.rotateKeys("passphrase".toCharArray())
        assertFalse(afterProcessDeath.status().first().rotationOwed)
        assertFalse(repository().status().first().rotationOwed)
    }

    @Test
    fun `a reset of the server copy ends the owed rotation too`() = runTest(dispatcher) {
        val sync = repository()
        sync.markRotationOwed()
        sync.resetServer("passphrase".toCharArray(), "new passphrase".toCharArray(), keepConfirmed = false)
        assertFalse(repository().status().first().rotationOwed)
    }

    @Test
    fun `a rotation done on another device ends the owed rotation here`() = runTest(dispatcher) {
        val sync = repository()
        sync.markRotationOwed()
        assertTrue(sync.status().first().rotationOwed)
        account.keyEpoch += 1u
        assertFalse(sync.status().first().rotationOwed)
        assertFalse(record.exists())
    }

    @Test
    fun `marking says whether it started owing, and clearing drops the record for good`() = runTest(dispatcher) {
        val sync = repository()
        assertTrue(sync.markRotationOwed())
        assertFalse(sync.markRotationOwed())
        sync.clearRotationOwed()
        assertFalse(record.exists())
        assertFalse(sync.status().first().rotationOwed)
        assertFalse(repository().status().first().rotationOwed)
    }

    @Test
    fun `a rotation owed before keys rotated elsewhere is not already owed`() = runTest(dispatcher) {
        val sync = repository()
        assertTrue(sync.markRotationOwed())
        assertFalse(sync.markRotationOwed())
        account.keyEpoch += 1u
        assertTrue(sync.markRotationOwed())
    }

    @Test
    fun `signing out drops the owed rotation with the account`() = runTest(dispatcher) {
        val sync = repository()
        sync.markRotationOwed()
        sync.signOut(discardUnpushed = false)
        assertFalse(repository().status().first().rotationOwed)
    }

    @Test
    fun `only a retired setting is removable, a live one names its screen and an unknown one names none`() =
        runTest(dispatcher) {
            assertEquals(
                listOf(
                    OversizedValue(SyncEntityKind.Setting, "akon-money:metrics:impulse-cats:v1", removable = true),
                    OversizedValue(SyncEntityKind.Setting, "akon-money.categories", screen = SettingScreen.Tags),
                    OversizedValue(
                        SyncEntityKind.Setting,
                        "akon-money:impulse:settings:v1",
                        screen = SettingScreen.Impulse,
                    ),
                    OversizedValue(SyncEntityKind.Setting, "akon-money:week-start:v1", screen = SettingScreen.Settings),
                    OversizedValue(SyncEntityKind.Setting, "akon-money:from-a-newer-app:v9"),
                    OversizedValue(SyncEntityKind.Expense, null),
                ),
                repository().oversizedValues(),
            )
        }
}

private object UnusedScheduling : SyncScheduling {
    override fun requestSync(delaySeconds: Long, schedule: SyncSchedule) = Unit

    override fun schedulePeriodic(schedule: SyncSchedule) = Unit

    override fun cancelAll() = Unit
}
