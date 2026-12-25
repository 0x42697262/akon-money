package com.wineff.akonmoney

import android.app.Application
import androidx.work.Configuration
import com.wineff.akonmoney.data.sync.SyncConfiguration

open class AkonApplication :
    Application(),
    Configuration.Provider {
    open val container: AppContainer by lazy { DataAppContainer(this, syncConfiguration()) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(ContainerWorkerFactory { container }).build()

    protected open fun syncConfiguration(): SyncConfiguration? = SyncConfiguration.fromBuild()
}
