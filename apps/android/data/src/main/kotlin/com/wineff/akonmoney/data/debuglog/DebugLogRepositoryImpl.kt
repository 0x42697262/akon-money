package com.wineff.akonmoney.data.debuglog

import com.wineff.akonmoney.data.backup.DocumentStreams
import com.wineff.akonmoney.data.core.mappingErrors
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.logName
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class DebugLogRepositoryImpl(
    private val file: DebugLogFile,
    private val dispatcher: CoroutineDispatcher,
    private val streams: DocumentStreams,
    private val scope: CoroutineScope,
) : DebugLogRepository {
    private val changes =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    val isEnabled: Boolean get() = file.isEnabled

    override fun info(): Flow<DebugLogInfo> = observe { file.info() }

    override fun lines(): Flow<List<String>> = observe { file.read().lines().filter { it.isNotBlank() } }

    override suspend fun setEnabled(enabled: Boolean) = change { file.setEnabled(enabled) }

    override suspend fun clear() = change { file.clear() }

    override suspend fun export(target: FileLocation) = withContext(dispatcher) {
        mappingErrors {
            val text = file.read().toByteArray()
            when (target) {
                is FileLocation.Path -> File(target.path).writeBytes(text)
                is FileLocation.Document -> streams.openOutput(target.uri).use { it.write(text) }
            }
        }
    }

    override fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>) {
        if (!file.isEnabled) return
        scope.launch(dispatcher) {
            file.record(level, service, DebugLogFormat.event(event, fields))
            changes.tryEmit(Unit)
        }
    }

    fun recordError(error: DomainError) = record(
        LogLevel.Error,
        REPOSITORY_SERVICE,
        ERROR_EVENT,
        mapOf(KIND_FIELD to kindOf(error), CODE_FIELD to error.code.logName()),
    )

    private suspend fun change(block: () -> Unit) {
        withContext(dispatcher) { mappingErrors(block) }
        changes.emit(Unit)
    }

    private fun <T> observe(block: () -> T): Flow<T> =
        changes.onStart { emit(Unit) }.mapLatest { withContext(dispatcher) { mappingErrors(block) } }

    private fun kindOf(error: DomainError): String = when (error) {
        is DomainError.Validation -> KIND_VALIDATION
        is DomainError.NotFound -> KIND_NOT_FOUND
        is DomainError.Storage -> KIND_STORAGE
        is DomainError.Network -> KIND_NETWORK
    }

    private companion object {
        const val REPOSITORY_SERVICE = "repository"
        const val ERROR_EVENT = "error"
        const val KIND_FIELD = "kind"
        const val CODE_FIELD = "code"
        const val KIND_VALIDATION = "validation"
        const val KIND_NOT_FOUND = "not_found"
        const val KIND_STORAGE = "storage"
        const val KIND_NETWORK = "network"
    }
}
