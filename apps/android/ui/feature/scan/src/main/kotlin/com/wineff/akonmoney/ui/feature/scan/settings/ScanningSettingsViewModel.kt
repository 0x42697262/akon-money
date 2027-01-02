package com.wineff.akonmoney.ui.feature.scan.settings

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ScanSpeed
import com.wineff.akonmoney.domain.scan.ModelCatalogEntry
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanReader
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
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
data class ScanningState(
    val loaded: Boolean = false,
    val settings: ScanSettings = ScanSettings(),
    val models: List<ModelCatalogEntry> = emptyList(),
    val testing: Boolean = false,
    val lastSpeed: ScanSpeed? = null,
    val showResult: Boolean = false,
)

sealed interface ScanningEvent {
    data class Error(val code: ErrorCode) : ScanningEvent
}

class ScanningSettingsViewModel(private val settings: ScanSettingsRepository, private val session: ScanSession) :
    ViewModel() {
    private val testing = MutableStateFlow(false)
    private val speed = MutableStateFlow<ScanSpeed?>(null)
    private val showResult = MutableStateFlow(false)
    private val eventChannel = Channel<ScanningEvent>(Channel.BUFFERED)
    private val catalog = settings.modelCatalog()

    val events: Flow<ScanningEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<ScanningState> =
        combine(settings.settings(), testing, speed, showResult) { current, busy, last, show ->
            ScanningState(true, current, catalog, busy, last, show)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ScanConstants.STOP_TIMEOUT_MILLIS), ScanningState())

    fun setSuggestTags(enabled: Boolean) = launchCatching { settings.setSuggestTags(enabled) }

    fun setReader(reader: ScanReader) = launchCatching { settings.setReader(reader) }

    fun setDetail(detail: ScanDetail) = launchCatching { settings.setDetail(detail) }

    fun setLayout(layout: ScanReviewLayout) = launchCatching { settings.setLayout(layout) }

    fun testSpeed() {
        if (testing.value) return
        testing.value = true
        launchCatching {
            try {
                speed.value = session.testSpeed(state.value.settings.reader)
                showResult.value = true
            } finally {
                testing.value = false
            }
        }
    }

    fun dismissResult() {
        showResult.value = false
    }

    private fun launchCatching(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(ScanningEvent.Error(error.code))
            }
        }
    }
}
