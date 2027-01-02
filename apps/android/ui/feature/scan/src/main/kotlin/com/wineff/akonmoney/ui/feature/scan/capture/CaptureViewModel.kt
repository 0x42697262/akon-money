package com.wineff.akonmoney.ui.feature.scan.capture

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ScanCorner
import com.wineff.akonmoney.domain.model.ScanCrop
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.scan.ScanBatchLimits
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Serializable

sealed interface CaptureStep {
    data object Camera : CaptureStep

    data class Permission(val denied: Boolean) : CaptureStep

    data object Picking : CaptureStep

    data object Loading : CaptureStep

    @Immutable
    data class Crop(val preview: ScanPreview, val corners: List<ScanCorner>, val quarterTurns: Int) : CaptureStep {
        val usable: Boolean get() = CropShape.usable(corners)
    }

    data class Failed(val code: ErrorCode?) : CaptureStep
}

@Immutable
data class CaptureState(
    val source: ScanSource,
    val step: CaptureStep,
    val position: Int = 1,
    val total: Int = 1,
    val added: Int = 0,
    val canTakeAnother: Boolean = false,
    val lostPhotos: Int = 0,
)

sealed interface CaptureEvent {
    data object Processing : CaptureEvent

    data object Close : CaptureEvent

    data object PickAgain : CaptureEvent
}

data class SavedQueue(val queue: ArrayList<String>, val added: Int, val total: Int) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class SavedCapture(
    val photo: String?,
    val corners: ArrayList<Float>,
    val quarterTurns: Int,
    val capture: Boolean,
) : Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

class CaptureViewModel(
    private val savedState: SavedStateHandle,
    private val source: ScanSource,
    private val images: ScanImages,
    private val session: ScanSession,
    cameraAllowed: Boolean,
    private val target: String? = null,
) : ViewModel() {
    private var saved: SavedCapture? = savedState[ScanConstants.CAPTURE_KEY]
    private val restored: Pair<SavedQueue, Int> = restoredQueue()
    private val queue = MutableStateFlow(restored.first)
    private val lost = MutableStateFlow(restored.second)
    private val step = MutableStateFlow(initialStep(cameraAllowed))
    private val eventChannel = Channel<CaptureEvent>(Channel.BUFFERED)
    private val current = MutableStateFlow(stateOf(step.value, queue.value, lost.value))

    val state: StateFlow<CaptureState> = current.asStateFlow()
    val events: Flow<CaptureEvent> = eventChannel.receiveAsFlow()

    init {
        viewModelScope.launch { combine(step, queue, lost, ::stateOf).collect { current.value = it } }
        saved?.photo?.let { photo -> load(photo, cornersOf(saved), saved?.quarterTurns ?: 0) }
    }

    private fun restoredQueue(): Pair<SavedQueue, Int> {
        val saved = savedState[ScanConstants.CAPTURE_QUEUE_KEY] ?: SavedQueue(ArrayList(), 0, 1)
        if (target != null || saved.added == 0 || session.batch.value.shown.isNotEmpty()) return saved to 0
        val kept = SavedQueue(saved.queue, 0, maxOf(1, saved.total - saved.added))
        savedState[ScanConstants.CAPTURE_QUEUE_KEY] = kept
        return kept to saved.added
    }

    private fun stateOf(value: CaptureStep, pending: SavedQueue, lostPhotos: Int) = CaptureState(
        source = source,
        step = value,
        position = pending.added + 1,
        total = if (source == ScanSource.Gallery) maxOf(pending.total, pending.added + 1) else pending.added + 1,
        added = pending.added,
        canTakeAnother =
        source == ScanSource.Camera && target == null && pending.added + 1 < ScanBatchLimits.MAX_PHOTOS,
        lostPhotos = lostPhotos,
    )

    private fun initialStep(cameraAllowed: Boolean): CaptureStep = when {
        saved?.photo != null -> CaptureStep.Loading
        source == ScanSource.Gallery -> CaptureStep.Picking
        cameraAllowed -> CaptureStep.Camera
        else -> CaptureStep.Permission(denied = false)
    }

    fun onPermission(granted: Boolean) {
        step.value = if (granted) CaptureStep.Camera else CaptureStep.Permission(denied = true)
    }

    fun captureFile(): String = images.newCaptureFile()

    fun onCaptured(path: String) {
        val earlier = saved?.takeIf { it.capture }?.photo
        if (earlier != null && earlier != path) viewModelScope.launch { images.discard(earlier) }
        remember(SavedCapture(path, ArrayList(), 0, capture = true))
        load(path, defaultCorners(), 0)
    }

    fun onCaptureFailed() {
        step.value = CaptureStep.Failed(null)
    }

    fun onPicked(uri: String?) {
        if (uri == null) {
            if (step.value !is CaptureStep.Crop) finish()
            return
        }
        remember(SavedCapture(uri, ArrayList(), 0, capture = false))
        load(uri, defaultCorners(), 0)
    }

    fun onPickedMany(uris: List<String>) {
        val kept = uris.take(if (target == null) ScanBatchLimits.MAX_PHOTOS else 1)
        val first = kept.firstOrNull()
        if (first == null) {
            onPicked(null)
            return
        }
        rememberQueue(SavedQueue(ArrayList(kept.drop(1)), queue.value.added, queue.value.added + kept.size))
        onPicked(first)
    }

    fun moveCorner(index: Int, dx: Float, dy: Float) = updateCrop { crop ->
        val corners =
            crop.corners.mapIndexed { position, corner ->
                if (position == index) {
                    ScanCorner((corner.x + dx).coerceIn(0f, 1f), (corner.y + dy).coerceIn(0f, 1f))
                } else {
                    corner
                }
            }
        crop.copy(corners = corners)
    }

    fun rotate() = updateCrop { crop ->
        val turned = crop.corners.map { ScanCorner(1f - it.y, it.x) }
        val reordered = listOf(turned[LAST], turned[0], turned[1], turned[2])
        crop.copy(
            preview = rotatedClockwise(crop.preview),
            corners = reordered,
            quarterTurns =
            (crop.quarterTurns + 1) % TURNS,
        )
    }

    fun retake() {
        val photo = saved?.photo
        val wasCapture = saved?.capture == true
        forget()
        viewModelScope.launch {
            if (photo != null && wasCapture) images.discard(photo)
            if (source == ScanSource.Gallery) {
                step.value = CaptureStep.Picking
                eventChannel.send(CaptureEvent.PickAgain)
            } else {
                step.value = CaptureStep.Camera
            }
        }
    }

    fun use() {
        val pending = queue.value
        val next = pending.queue.firstOrNull()
        if (!hand(more = next != null)) return
        if (next != null) {
            rememberQueue(SavedQueue(ArrayList(pending.queue.drop(1)), pending.added + 1, pending.total))
            remember(SavedCapture(next, ArrayList(), 0, capture = false))
            load(next, defaultCorners(), 0)
            return
        }
        rememberQueue(pending.copy(added = pending.added + 1))
        viewModelScope.launch { eventChannel.send(if (target == null) CaptureEvent.Processing else CaptureEvent.Close) }
    }

    fun dismissLost() {
        lost.value = 0
    }

    fun takeAnother() {
        if (!state.value.canTakeAnother || !hand(more = true)) return
        rememberQueue(queue.value.copy(added = queue.value.added + 1))
        step.value = CaptureStep.Camera
    }

    fun leave() {
        val photo = saved?.photo
        val wasCapture = saved?.capture == true
        forget()
        if (photo != null && wasCapture) viewModelScope.launch { images.discard(photo) }
        finish()
    }

    private fun finish() {
        if (queue.value.added > 0 && target == null) {
            session.doneAdding()
            viewModelScope.launch { eventChannel.send(CaptureEvent.Processing) }
        } else {
            viewModelScope.launch { eventChannel.send(CaptureEvent.Close) }
        }
    }

    private fun hand(more: Boolean): Boolean {
        val crop = (step.value as? CaptureStep.Crop)?.takeIf { it.usable }
        val photo = saved?.photo
        if (crop == null || photo == null) return false
        val area = ScanCrop(crop.corners, crop.quarterTurns)
        val camera = saved?.capture == true
        val thumbnail = crop.preview.scaledTo(ScanBatchLimits.THUMBNAIL_SIDE)
        when {
            target != null -> session.addPhoto(photo, area, camera, thumbnail, target = target)
            queue.value.added == 0 -> session.startBatch(photo, area, camera, thumbnail, more)
            else -> session.addPhoto(photo, area, camera, thumbnail, more = more)
        }
        forget()
        return true
    }

    private fun rememberQueue(value: SavedQueue) {
        queue.value = value
        savedState[ScanConstants.CAPTURE_QUEUE_KEY] = value
    }

    private fun load(photo: String, corners: List<ScanCorner>, quarterTurns: Int) {
        step.value = CaptureStep.Loading
        viewModelScope.launch {
            try {
                var preview = images.preview(photo, ScanConstants.PREVIEW_SIDE)
                repeat(quarterTurns) { preview = rotatedClockwise(preview) }
                step.value = CaptureStep.Crop(preview, corners, quarterTurns)
            } catch (error: DomainError) {
                val wasCapture = saved?.capture == true
                forget()
                if (wasCapture) images.discard(photo)
                step.value = CaptureStep.Failed(error.code)
            }
        }
    }

    private fun updateCrop(change: (CaptureStep.Crop) -> CaptureStep.Crop) {
        step.update { value -> if (value is CaptureStep.Crop) change(value) else value }
        val crop = step.value as? CaptureStep.Crop ?: return
        saved?.let {
            val flat = ArrayList(crop.corners.flatMap { corner -> listOf(corner.x, corner.y) })
            remember(it.copy(corners = flat, quarterTurns = crop.quarterTurns))
        }
    }

    private fun remember(value: SavedCapture) {
        saved = value
        savedState[ScanConstants.CAPTURE_KEY] = value
    }

    private fun forget() {
        saved = null
        savedState[ScanConstants.CAPTURE_KEY] = null
    }

    private fun cornersOf(value: SavedCapture?): List<ScanCorner> {
        val flat = value?.corners.orEmpty()
        if (flat.size != CORNER_VALUES) return defaultCorners()
        return flat.chunked(2).map { ScanCorner(it[0], it[1]) }
    }

    companion object {
        private const val TURNS = 4
        private const val LAST = 3
        private const val CORNER_VALUES = 8

        fun defaultCorners(): List<ScanCorner> {
            val low = ScanConstants.CROP_INSET
            val high = 1f - ScanConstants.CROP_INSET
            return listOf(ScanCorner(low, low), ScanCorner(high, low), ScanCorner(high, high), ScanCorner(low, high))
        }

        fun rotatedClockwise(preview: ScanPreview): ScanPreview {
            val width = preview.width
            val height = preview.height
            val out = IntArray(preview.pixels.size)
            for (y in 0 until height) {
                for (x in 0 until width) {
                    out[x * height + (height - 1 - y)] = preview.pixels[y * width + x]
                }
            }
            return ScanPreview(height, width, out)
        }
    }
}
