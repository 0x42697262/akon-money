package com.wineff.akonmoney

import android.app.Application
import androidx.work.Configuration

open class AkonApplication :
    Application(),
    Configuration.Provider {
    open val container: AppContainer by lazy { DataAppContainer(this) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .apply { (container as? DataAppContainer)?.let { setWorkerFactory(it.workerFactory) } }
            .build()
}
