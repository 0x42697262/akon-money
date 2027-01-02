package com.wineff.akonmoney.domain.scan

import com.wineff.akonmoney.domain.model.OcrStats
import com.wineff.akonmoney.domain.model.ScanPreview

enum class ScanStage { Preparing, FindingText, UnderstandingRows, MatchingTags }

data class ScanTimings(
    val ocr: OcrStats?,
    val lines: Int,
    val meanConfidence: Double?,
    val parseMillis: Long?,
    val tagsMillis: Long?,
    val median: Double? = null,
    val unreadableBelow: Double? = null,
)

sealed interface ScanPhotoState {
    data object Waiting : ScanPhotoState

    data class Reading(val stage: ScanStage, val fraction: Float, val lines: Int? = null, val ocr: OcrStats? = null) :
        ScanPhotoState

    data class Done(val result: ScanResult, val timings: ScanTimings, val millis: Long) : ScanPhotoState

    data class Failed(val failure: ScanFailure, val timings: ScanTimings? = null) : ScanPhotoState
}

data class ScanPhoto(
    val id: Long,
    val fromCamera: Boolean,
    val thumbnail: ScanPreview?,
    val state: ScanPhotoState,
    val removed: Boolean = false,
    val target: String? = null,
    val number: Int = 0,
) {
    val settled: Boolean get() = state is ScanPhotoState.Done || state is ScanPhotoState.Failed
}

data class ScanBatch(val photos: List<ScanPhoto> = emptyList(), val collecting: Boolean = false) {
    val shown: List<ScanPhoto> get() = photos.filter { !it.removed && it.target == null }

    val finished: Boolean get() = !collecting && shown.isNotEmpty() && shown.all { it.settled }

    val rows: Int get() = shown.sumOf { (it.state as? ScanPhotoState.Done)?.result?.parse?.rows?.size ?: 0 }
}

object ScanBatchLimits {
    const val MAX_PHOTOS = 10
    const val THUMBNAIL_SIDE = 160
}
