package com.wineff.akonmoney.ui.feature.settings.advanced

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.settings.SettingsConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@Immutable
data class AdvancedState(
    val load: LoadState = LoadState.Loading,
    val log: DebugLogInfo? = null,
    val stats: DbStats? = null,
)

class AdvancedViewModel(backup: BackupRepository, private val debugLog: DebugLogRepository) : ViewModel() {
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<DebugLogEvent>(Channel.BUFFERED)

    val events: Flow<DebugLogEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<AdvancedState> =
        combine(debugLog.info(), backup.stats()) { log, stats -> AdvancedState(LoadState.Content, log, stats) }
            .recoverLoad(loadRetry) { AdvancedState(LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(SettingsConstants.STOP_TIMEOUT_MILLIS),
                AdvancedState(),
            )

    fun retry() = loadRetry.retry()

    fun setLogging(enabled: Boolean) {
        viewModelScope.launch {
            try {
                debugLog.setEnabled(enabled)
            } catch (_: DomainError) {
                eventChannel.send(DebugLogEvent.Failed)
            }
        }
    }
}

sealed interface DebugLogEvent {
    data object Exported : DebugLogEvent

    data object Cleared : DebugLogEvent

    data object Failed : DebugLogEvent
}

@Immutable
data class DebugLogState(
    val load: LoadState = LoadState.Loading,
    val info: DebugLogInfo = DebugLogInfo(enabled = false, sizeBytes = 0, entries = 0),
    val lines: List<String> = emptyList(),
    val confirmClear: Boolean = false,
)

class DebugLogViewModel(private val debugLog: DebugLogRepository) : ViewModel() {
    private val confirmClear = MutableStateFlow(false)
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<DebugLogEvent>(Channel.BUFFERED)

    val events: Flow<DebugLogEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<DebugLogState> =
        combine(debugLog.info(), debugLog.lines(), confirmClear) { info, lines, confirm ->
            DebugLogState(load = LoadState.Content, info = info, lines = lines, confirmClear = confirm)
        }.recoverLoad(loadRetry) { DebugLogState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(SettingsConstants.STOP_TIMEOUT_MILLIS),
                DebugLogState(),
            )

    fun retry() = loadRetry.retry()

    fun setLogging(enabled: Boolean) = run(null) { debugLog.setEnabled(enabled) }

    fun askClear() {
        confirmClear.value = true
    }

    fun dismissClear() {
        confirmClear.value = false
    }

    fun confirmClear() {
        confirmClear.value = false
        run(DebugLogEvent.Cleared) { debugLog.clear() }
    }

    fun export(uri: String) = run(DebugLogEvent.Exported) { debugLog.export(FileLocation.Document(uri)) }

    private fun run(success: DebugLogEvent?, block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
                success?.let { eventChannel.send(it) }
            } catch (_: DomainError) {
                eventChannel.send(DebugLogEvent.Failed)
            }
        }
    }
}
