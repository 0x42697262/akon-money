package com.wineff.akonmoney.ui.feature.scan.processing

import androidx.compose.runtime.Immutable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.ScanConfirmation
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.scan.ScanBatch
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanFailure
import com.wineff.akonmoney.domain.scan.ScanPhoto
import com.wineff.akonmoney.domain.scan.ScanPhotoState
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.domain.scan.ScanStage
import com.wineff.akonmoney.domain.scan.ScanTimings
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

enum class ProcessingStep { Reading, Understanding }

enum class PhotoStatus { Waiting, Reading, Done, Failed }

@Immutable
data class PhotoLabel(val confirmation: ScanConfirmation?, val name: String?)

@Immutable
data class ProcessingPhotoUi(
    val id: Long,
    val number: Int,
    val thumbnail: ScanPreview?,
    val status: PhotoStatus,
    val stage: ScanStage? = null,
    val lines: Int? = null,
    val rows: Int = 0,
    val label: PhotoLabel? = null,
    val date: LocalDate? = null,
    val readMillis: Long? = null,
    val failure: ScanFailure? = null,
    val timings: ScanTimings? = null,
    val secondsLeft: Int? = null,
    val removable: Boolean = false,
    val tagsFromHistory: Boolean = false,
)

@Immutable
data class ProcessingState(
    val step: ProcessingStep = ProcessingStep.Reading,
    val fraction: Float = 0f,
    val secondsLeft: Int? = null,
    val failure: ScanFailure? = null,
    val fromCamera: Boolean = true,
    val detail: ScanDetail = ScanDetail.Detailed,
    val photos: List<ProcessingPhotoUi> = emptyList(),
    val done: Boolean = false,
    val current: Int = 1,
    val readCount: Int = 0,
    val failedCount: Int = 0,
    val rowCount: Int = 0,
    val lost: Boolean = false,
) {
    val several: Boolean get() = photos.size > 1
}

sealed interface ProcessingEvent {
    data object OpenReview : ProcessingEvent

    data object Canceled : ProcessingEvent

    data object Background : ProcessingEvent

    data class Removed(val id: Long, val number: Int) : ProcessingEvent
}

class ProcessingViewModel(
    private val session: ScanSession,
    private val clock: Clock,
    settings: ScanSettingsRepository? = null,
) : ViewModel() {
    private val started = clock.millis()
    private val readingSince = mutableMapOf<Long, Long>()
    private val lost = session.batch.value.shown.isEmpty()
    private val eventChannel = Channel<ProcessingEvent>(Channel.BUFFERED)
    private val detailFlow: Flow<ScanSettings> = settings?.settings() ?: flowOf(ScanSettings())

    val events: Flow<ProcessingEvent> = eventChannel.receiveAsFlow()

    val state: StateFlow<ProcessingState> =
        combine(session.batch, detailFlow) { batch, current -> stateOf(batch, current.detail) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(ScanConstants.STOP_TIMEOUT_MILLIS),
                stateOf(session.batch.value, ScanDetail.Detailed),
            )

    init {
        viewModelScope.launch {
            session.batch.collect { batch ->
                if (batch.opensAlone() && session.watched) eventChannel.send(ProcessingEvent.OpenReview)
            }
        }
    }

    fun onVisible(visible: Boolean) {
        session.watched = visible
        if (visible && session.batch.value.opensAlone()) {
            viewModelScope.launch { eventChannel.send(ProcessingEvent.OpenReview) }
        }
    }

    fun openReview() {
        viewModelScope.launch { eventChannel.send(ProcessingEvent.OpenReview) }
    }

    fun cancel() {
        session.cancel()
        viewModelScope.launch { eventChannel.send(ProcessingEvent.Canceled) }
    }

    fun keepUsingTheApp() {
        session.watched = false
        viewModelScope.launch { eventChannel.send(ProcessingEvent.Background) }
    }

    fun remove(id: Long) {
        val number = state.value.photos.firstOrNull { it.id == id }?.number ?: return
        val others = session.batch.value.shown.count { it.id != id }
        if (others == 0) {
            cancel()
            return
        }
        if (session.remove(id)) viewModelScope.launch { eventChannel.send(ProcessingEvent.Removed(id, number)) }
    }

    fun undoRemove(id: Long) = session.restore(id)

    fun expireRemoval(id: Long) = session.expire(id)

    fun dismissFailure() = session.dismissFailure()

    override fun onCleared() {
        session.watched = false
    }

    private fun stateOf(batch: ScanBatch, detail: ScanDetail): ProcessingState {
        val all = batch.photos.filter { it.target == null }
        val numbers = all.mapIndexed { index, photo ->
            photo.id to (photo.number.takeIf { it > 0 } ?: (index + 1))
        }.toMap()
        val shown = batch.shown
        val photos = shown.map { photoUi(it, numbers.getValue(it.id), batch) }
        val single = shown.singleOrNull()?.state
        val reading = shown.indexOfFirst { it.state is ScanPhotoState.Reading }
        val waiting = shown.indexOfFirst { it.state == ScanPhotoState.Waiting }
        val settled = shown.count { it.settled }
        val fraction = if (single != null) fractionOf(single) else batchFraction(shown)
        return ProcessingState(
            step = if (single is ScanPhotoState.Reading && single.stage > ScanStage.FindingText) {
                ProcessingStep.Understanding
            } else {
                ProcessingStep.Reading
            },
            fraction = fraction,
            secondsLeft = batchSecondsLeft(shown),
            failure = (single as? ScanPhotoState.Failed)?.failure?.takeIf { !batch.collecting },
            fromCamera = session.fromCamera,
            detail = detail,
            photos = photos,
            done = batch.finished,
            current = (
                if (reading >= 0) {
                    reading
                } else if (waiting >= 0) {
                    waiting
                } else {
                    settled - 1
                }
                ) + 1,
            readCount = shown.count { it.state is ScanPhotoState.Done },
            failedCount = shown.count { it.state is ScanPhotoState.Failed },
            rowCount = batch.rows,
            lost = lost,
        )
    }

    private fun photoUi(photo: ScanPhoto, number: Int, batch: ScanBatch): ProcessingPhotoUi {
        val base =
            ProcessingPhotoUi(
                id = photo.id,
                number = number,
                thumbnail = photo.thumbnail,
                status = PhotoStatus.Waiting,
                removable = photo.state !is ScanPhotoState.Reading && !batch.finished && batch.shown.size > 1,
            )
        return when (val state = photo.state) {
            ScanPhotoState.Waiting -> base

            is ScanPhotoState.Reading -> {
                val since = sinceOf(photo.id)
                base.copy(
                    status = PhotoStatus.Reading,
                    stage = state.stage,
                    lines = state.lines,
                    secondsLeft = secondsLeft(fractionOf(state), since),
                    timings = state.ocr?.let { ScanTimings(it, state.lines ?: 0, null, null, null) },
                )
            }

            is ScanPhotoState.Done -> {
                val parse = state.result.parse
                base.copy(
                    status = PhotoStatus.Done,
                    lines = state.timings.lines,
                    rows = parse.rows.size,
                    label = PhotoLabel(
                        parse.confirmation,
                        parse.payee?.takeIf { parse.confirmation != null } ?: parse.storeName,
                    ),
                    date = parse.date ?: parse.rows.mapNotNull { it.date }.distinct().singleOrNull(),
                    readMillis = state.millis,
                    timings = state.timings,
                    tagsFromHistory = state.result.suggestions.any { it.isNotEmpty() },
                )
            }

            is ScanPhotoState.Failed ->
                base.copy(status = PhotoStatus.Failed, failure = state.failure, timings = state.timings)
        }
    }

    private fun ScanBatch.opensAlone(): Boolean = finished && shown.size == 1 && rows > 0

    private fun sinceOf(id: Long): Long =
        readingSince.getOrPut(id) { if (readingSince.isEmpty()) started else clock.millis() }

    private fun fractionOf(state: ScanPhotoState): Float = when (state) {
        ScanPhotoState.Waiting -> 0f

        is ScanPhotoState.Reading -> when (state.stage) {
            ScanStage.Preparing -> 0f
            ScanStage.FindingText -> state.fraction * READING_SHARE
            ScanStage.UnderstandingRows, ScanStage.MatchingTags -> MATCHING_FRACTION
        }

        is ScanPhotoState.Done, is ScanPhotoState.Failed -> 1f
    }

    private fun batchFraction(shown: List<ScanPhoto>): Float =
        if (shown.isEmpty()) 0f else shown.map { fractionOf(it.state).toDouble() }.average().toFloat()

    private fun secondsLeft(fraction: Float, since: Long = started): Int? {
        if (fraction < MIN_FRACTION) return null
        val elapsed = clock.millis() - since
        val left = (elapsed * (1f - fraction) / fraction).toLong() / MILLIS_PER_SECOND
        return left.toInt().coerceAtLeast(1)
    }

    private fun batchSecondsLeft(shown: List<ScanPhoto>): Int? {
        if (shown.isEmpty() || shown.all { it.settled }) return if (shown.size == 1) 0 else null
        val current = shown.firstOrNull { it.state is ScanPhotoState.Reading }
        val since = current?.let { sinceOf(it.id) } ?: started
        val fraction = current?.let { fractionOf(it.state) } ?: 0f
        val elapsed = clock.millis() - since
        val measured = fraction >= MIN_FRACTION
        val finished = shown.mapNotNull { (it.state as? ScanPhotoState.Done)?.millis }
        val perPhoto =
            finished.takeIf { it.isNotEmpty() }?.average()?.toLong()
                ?: (elapsed / fraction).toLong().takeIf { measured }
        val currentLeft = if (measured) (elapsed * (1f - fraction) / fraction).toLong() else perPhoto
        val waiting = shown.count { it.state == ScanPhotoState.Waiting }
        return if (currentLeft == null || perPhoto == null) {
            null
        } else {
            ((currentLeft + perPhoto * waiting) / MILLIS_PER_SECOND).toInt().coerceAtLeast(1)
        }
    }

    private companion object {
        const val READING_SHARE = 0.9f
        const val MATCHING_FRACTION = 0.95f
        const val MIN_FRACTION = 0.1f
        const val MILLIS_PER_SECOND = 1_000L
    }
}
