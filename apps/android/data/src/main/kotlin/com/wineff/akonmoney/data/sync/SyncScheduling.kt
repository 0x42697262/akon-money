package com.wineff.akonmoney.data.sync

import androidx.work.BackoffPolicy
import androidx.work.NetworkType

interface SyncScheduling {
    fun requestSync(delaySeconds: Long = SyncWorkPlan.AFTER_REQUEST_DELAY_SECONDS)

    fun schedulePeriodic()

    fun cancelAll()
}

object SyncWorkPlan {
    const val AFTER_REQUEST_DELAY_SECONDS = 10L
    const val PERIODIC_HOURS = 6L
    const val BACKOFF_SECONDS = 30L
    const val MAX_DELAY_SECONDS = 86_400L
    val BACKOFF_POLICY: BackoffPolicy = BackoffPolicy.EXPONENTIAL
    val NETWORK: NetworkType = NetworkType.CONNECTED
}
