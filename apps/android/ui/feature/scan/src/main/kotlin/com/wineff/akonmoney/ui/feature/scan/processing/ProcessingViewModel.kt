package com.wineff.akonmoney.ui.feature.scan.processing

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanProgress
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock

enum class ProcessingStep { Reading, Understanding }

@Immutable
data class ProcessingState(
    val step: ProcessingStep = ProcessingStep.Reading,
    val fraction: Float = 0f,
    val secondsLeft: Int? = null,
    val failure: ScanFailure? = null,
    val fromCamera: Boolean = true,
)

sealed interface ProcessingEvent {
    data object OpenReview : ProcessingEvent

    data object Canceled : ProcessingEvent

    data object Background : ProcessingEvent
}

class ProcessingViewModel(private val session: ScanSession, private val clock: Clock) : ViewModel() {
    private val started = clock.millis()
    private val eventChannel = Channel<ProcessingEvent>(Channel.BUFFERED)

    val events: Flow<ProcessingEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<ProcessingState> =
        session.progress
            .map(::stateOf)
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(ScanConstants.STOP_TIMEOUT_MILLIS),
                stateOf(session.progress.value),
            )

    init {
        viewModelScope.launch {
            session.progress.collect { progress ->
                if (progress is ScanProgress.Ready && session.watched) eventChannel.send(ProcessingEvent.OpenReview)
            }
        }
    }

    fun onVisible(visible: Boolean) {
        session.watched = visible
        if (visible && session.progress.value is ScanProgress.Ready) {
            viewModelScope.launch { eventChannel.send(ProcessingEvent.OpenReview) }
        }
    }

    fun cancel() {
        session.cancel()
        viewModelScope.launch { eventChannel.send(ProcessingEvent.Canceled) }
    }

    fun keepUsingTheApp() {
        session.watched = false
        viewModelScope.launch { eventChannel.send(ProcessingEvent.Background) }
    }

    fun dismissFailure() = session.dismissFailure()

    override fun onCleared() {
        session.watched = false
    }

    private fun stateOf(progress: ScanProgress): ProcessingState =
        progressOf(progress).copy(fromCamera = session.fromCamera)

    private fun progressOf(progress: ScanProgress): ProcessingState = when (progress) {
        is ScanProgress.Reading -> {
            val fraction = progress.fraction * READING_SHARE
            ProcessingState(ProcessingStep.Reading, fraction, secondsLeft(fraction))
        }

        ScanProgress.Matching -> ProcessingState(
            ProcessingStep.Understanding,
            MATCHING_FRACTION,
            secondsLeft(MATCHING_FRACTION),
        )

        is ScanProgress.Ready -> ProcessingState(ProcessingStep.Understanding, 1f, 0)

        is ScanProgress.Failed -> ProcessingState(failure = progress.failure)

        ScanProgress.Idle -> ProcessingState()
    }

    private fun secondsLeft(fraction: Float): Int? {
        if (fraction < MIN_FRACTION) return null
        val elapsed = clock.millis() - started
        val left = (elapsed * (1f - fraction) / fraction).toLong() / MILLIS_PER_SECOND
        return left.toInt().coerceAtLeast(1)
    }

    private companion object {
        const val READING_SHARE = 0.9f
        const val MATCHING_FRACTION = 0.95f
        const val MIN_FRACTION = 0.1f
        const val MILLIS_PER_SECOND = 1_000L
    }
}
