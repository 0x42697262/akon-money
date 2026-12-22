package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.domain.repository.LogLevel

internal fun interface EventLog {
    fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>)
}
