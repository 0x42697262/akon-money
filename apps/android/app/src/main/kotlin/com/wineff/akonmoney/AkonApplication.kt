package com.wineff.akonmoney

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.Configuration
import com.wineff.akonmoney.data.debuglog.installCrashSummary
import com.wineff.akonmoney.data.sync.SyncConfiguration

open class AkonApplication :
    Application(),
    Configuration.Provider {
    open val container: AppContainer by lazy { DataAppContainer(this, syncConfiguration()) }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(ContainerWorkerFactory { container }).build()

    override fun onCreate() {
        super.onCreate()
        installCrashSummary(this)
        processLifecycle().addObserver(AppOpenObserver { container.onAppOpened() })
    }

    protected open fun syncConfiguration(): SyncConfiguration? = SyncConfiguration.fromBuild()

    protected open fun processLifecycle(): Lifecycle = ProcessLifecycleOwner.get().lifecycle
}

class AppOpenObserver(private val onOpen: () -> Unit) : DefaultLifecycleObserver {
    override fun onStart(owner: LifecycleOwner) = onOpen()
}
