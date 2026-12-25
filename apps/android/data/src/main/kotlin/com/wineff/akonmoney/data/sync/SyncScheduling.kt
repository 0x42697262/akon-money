package com.wineff.akonmoney.data.sync

interface SyncScheduling {
    fun requestSync()

    fun schedulePeriodic()

    fun cancelAll()
}
