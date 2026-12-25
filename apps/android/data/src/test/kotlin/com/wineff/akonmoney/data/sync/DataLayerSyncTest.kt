package com.wineff.akonmoney.data.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.wineff.akonmoney.data.DataLayer
import com.wineff.akonmoney.data.FakeCore
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.clockAt
import com.wineff.akonmoney.data.core.AkonCore
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.data.syncIdentityDir
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.ffi.HttpSender
import com.wineff.akonmoney.ffi.KeystoreSealer
import com.wineff.akonmoney.ffi.RecoveryKeyNoticeOut
import com.wineff.akonmoney.ffi.SyncClientInterface
import com.wineff.akonmoney.ffi.SyncConfig
import com.wineff.akonmoney.ffi.SyncStateOut
import com.wineff.akonmoney.ffi.SyncStatusOut
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val KEY_HEX = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
private const val WAIT_MILLIS = 5_000L
private const val POLL_MILLIS = 20L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DataLayerSyncTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class SyncingCore(store: FakeStore, private val client: SyncClientInterface) :
        AkonCore by FakeCore(store) {
        var built = false

        override fun syncClient(config: SyncConfig, sealer: KeystoreSealer, sender: HttpSender): SyncClientInterface {
            built = true
            return client
        }
    }

    private class Unpushed : SyncClientInterface by UnusedClient {
        override fun hasUnpushed(): Boolean = true

        override fun status(): SyncStatusOut =
            SyncStatusOut(SyncStateOut.SIGNED_IN, 0uL, 1u, 0uL, RecoveryKeyNoticeOut.NONE, "juan", null)
    }

    @Test
    fun `building the data layer touches no WorkManager, and a local write with an unpushed edit asks for a sync`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val core = SyncingCore(FakeStore(), Unpushed())
        val data = DataLayer(
            context = context,
            scope = scope,
            rateSource = RateSource { _, _, _ -> error("unused") },
            dispatcher = Dispatchers.IO,
            clock = clockAt("2026-11-15T04:00:00Z"),
            databaseName = "sync-test.db",
            syncConfiguration = SyncConfiguration.of("https://sync.example.invalid", KEY_HEX),
            openCore = { core },
        )
        val work = WorkManager.getInstance(context)
        assertTrue(work.getWorkInfosForUniqueWork(SyncConstants.WORK_NOW).get().isEmpty())
        runBlocking { data.preferences.setThemeMode(ThemeMode.Dark) }
        val deadline = System.nanoTime() + WAIT_MILLIS * NANOS_PER_MILLI
        while (work.getWorkInfosForUniqueWork(SyncConstants.WORK_NOW).get().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(POLL_MILLIS)
        }
        assertEquals(1, work.getWorkInfosForUniqueWork(SyncConstants.WORK_NOW).get().size)
        scope.cancel()
    }

    @Test
    fun `a foreground request on a signed-in phone asks for a sync`() {
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).build(),
        )
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val data = DataLayer(
            context = context,
            scope = scope,
            rateSource = RateSource { _, _, _ -> error("unused") },
            dispatcher = Dispatchers.IO,
            clock = clockAt("2026-11-15T04:00:00Z"),
            databaseName = "sync-foreground.db",
            syncConfiguration = SyncConfiguration.of("https://sync.example.invalid", KEY_HEX),
            openCore = { SyncingCore(FakeStore(), Unpushed()) },
        )
        runBlocking { data.sync.requestSync() }
        assertEquals(1, WorkManager.getInstance(context).getWorkInfosForUniqueWork(SyncConstants.WORK_NOW).get().size)
        scope.cancel()
    }

    @Test
    fun `the sealed identity lives under the no-backup directory`() {
        assertEquals(context.noBackupFilesDir, syncIdentityDir(context).parentFile)
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
    }
}
