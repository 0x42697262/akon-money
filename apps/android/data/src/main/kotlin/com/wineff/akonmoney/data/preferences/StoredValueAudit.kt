package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.DataLogEvents
import com.wineff.akonmoney.data.core.EventLog
import com.wineff.akonmoney.domain.repository.LogLevel

internal class StoredValueAudit(private val log: EventLog) {
    private val reported = mutableSetOf<String>()

    @Synchronized
    fun observe(malformedKeys: Set<String>) {
        malformedKeys.filterNot(reported::contains).sorted().forEach { key ->
            log.record(
                LogLevel.Warn,
                DataLogEvents.STORE_SERVICE,
                DataLogEvents.STORED_VALUE_MALFORMED,
                mapOf(DataLogEvents.KEY_FIELD to key),
            )
        }
        reported.retainAll(malformedKeys)
        reported.addAll(malformedKeys)
    }

    @Synchronized
    fun reset(key: String) {
        reported.remove(key)
        log.record(
            LogLevel.Warn,
            DataLogEvents.STORE_SERVICE,
            DataLogEvents.STORED_VALUE_RESET,
            mapOf(DataLogEvents.KEY_FIELD to key),
        )
    }
}
