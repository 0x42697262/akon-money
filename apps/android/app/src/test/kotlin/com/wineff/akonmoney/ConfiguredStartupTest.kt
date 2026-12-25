package com.wineff.akonmoney

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import com.wineff.akonmoney.data.sync.SyncConfiguration
import com.wineff.akonmoney.data.sync.SyncWorker
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

private const val SERVER = "https://sync.example.invalid"
private const val KEY_HEX = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
private const val STARTUP_TIMEOUT_MILLIS = 60_000L

class ConfiguredSyncApplication : AkonApplication() {
    private val building = ThreadLocal.withInitial { false }
    var containerReads = 0
        private set

    override fun syncConfiguration(): SyncConfiguration? = SyncConfiguration.of(SERVER, KEY_HEX)

    override val container: AppContainer
        get() {
            containerReads++
            check(!building.get()) { REENTERED }
            building.set(true)
            try {
                return super.container
            } finally {
                building.set(false)
            }
        }

    private companion object {
        const val REENTERED = "the container was read again while it was being built"
    }
}

@RunWith(AndroidJUnit4::class)
@Config(application = ConfiguredSyncApplication::class, sdk = [35])
class ConfiguredStartupTest {
    private val app: ConfiguredSyncApplication = ApplicationProvider.getApplicationContext()

    @Test(timeout = STARTUP_TIMEOUT_MILLIS)
    fun aConfiguredBuildBuildsItsContainerAndOpensItsScreens() {
        val container = assertIs<DataAppContainer>(app.container)
        assertTrue(container.sync.configured)
        container.onForeground()
    }

    @Test(timeout = STARTUP_TIMEOUT_MILLIS)
    fun workManagersConfigurationNeverReadsTheContainer() {
        app.workManagerConfiguration
        assertEquals(0, app.containerReads)
    }

    @Test(timeout = STARTUP_TIMEOUT_MILLIS)
    fun buildingTheContainerNeverInitializesWorkManager() {
        app.container
        assertFalse(WorkManager.isInitialized())
    }

    @Test(timeout = STARTUP_TIMEOUT_MILLIS)
    fun aColdStartForAScheduledSyncInitializesWorkManagerFirstAndThenBuildsTheSyncWorker() {
        WorkManager.getInstance(app)
        val worker =
            TestListenableWorkerBuilder<SyncWorker>(app)
                .setWorkerFactory(app.workManagerConfiguration.workerFactory)
                .build()
        assertIs<SyncWorker>(worker)
    }
}
