package com.wineff.akonmoney

import android.content.Context
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters

class ContainerWorkerFactory(private val container: () -> AppContainer) : WorkerFactory() {
    override fun createWorker(
        appContext: Context,
        workerClassName: String,
        workerParameters: WorkerParameters,
    ): ListenableWorker? = (container() as? DataAppContainer)
        ?.workerFactory
        ?.createWorker(appContext, workerClassName, workerParameters)
}
