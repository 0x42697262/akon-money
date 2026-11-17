package com.wineff.akonmoney.domain.repository

import com.wineff.akonmoney.domain.model.FileLocation
import kotlinx.coroutines.flow.Flow

enum class LogLevel {
    Debug,
    Info,
    Warn,
    Error,
}

data class DebugLogInfo(val enabled: Boolean, val sizeBytes: Long, val entries: Int)

interface DebugLogRepository {
    fun info(): Flow<DebugLogInfo>

    fun lines(): Flow<List<String>>

    suspend fun setEnabled(enabled: Boolean)

    suspend fun clear()

    suspend fun export(target: FileLocation)

    fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?> = emptyMap())
}
