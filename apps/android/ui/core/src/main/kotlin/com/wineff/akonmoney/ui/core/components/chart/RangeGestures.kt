package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.MutableState
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import kotlin.math.abs

object RangeGestures {
    fun tap(index: Int, current: ChartRange?, lastSelectable: Int): ChartRange? = when {
        index > lastSelectable -> null
        current == null -> ChartRange(index, index)
        index !in current -> null
        current.isSingle -> current
        else -> ChartRange(index, index)
    }

    fun anchorFor(downX: Float, slot: Float, current: ChartRange?, knobReach: Float, downIndex: Int): Int {
        if (current == null) return downIndex
        val left = current.start * slot
        val right = (current.end + 1) * slot
        val toLeft = abs(downX - left)
        val toRight = abs(downX - right)
        return when {
            toRight <= knobReach && toRight <= toLeft -> current.start
            toLeft <= knobReach -> current.end
            else -> downIndex
        }
    }

    fun clamp(range: ChartRange, lastSelectable: Int): ChartRange? {
        if (lastSelectable < 0 || range.start > lastSelectable) return null
        return ChartRange(range.start, minOf(range.end, lastSelectable))
    }
}

internal suspend fun PointerInputScope.detectRangeGestures(
    count: () -> Int,
    lastSelectable: () -> Int,
    committed: () -> ChartRange?,
    knobReach: Float,
    live: MutableState<ChartRange?>,
    onRange: (ChartRange?) -> Unit,
) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val days = count()
        val width = size.width.toFloat()
        val slot = if (days > 0) width / days else 0f
        fun indexAt(x: Float): Int = ChartSelection.slotAt(x, width, days) ?: 0
        val downIndex = indexAt(down.position.x)
        val drag =
            awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
        if (drag == null) {
            val tapped = currentEvent.changes.any {
                it.id == down.id && it.changedToUpIgnoreConsumed() && !it.isConsumed
            }
            if (days > 0 && tapped) {
                onRange(RangeGestures.tap(downIndex, committed(), lastSelectable()))
            }
            return@awaitEachGesture
        }
        if (days == 0) return@awaitEachGesture
        val anchor = RangeGestures.anchorFor(down.position.x, slot, committed(), knobReach, downIndex)
        val limit = lastSelectable()
        live.value = RangeGestures.clamp(ChartRange.between(anchor, indexAt(drag.position.x)), limit)
        val finished =
            horizontalDrag(drag.id) { change ->
                change.consume()
                val next = RangeGestures.clamp(ChartRange.between(anchor, indexAt(change.position.x)), limit)
                if (next != live.value) live.value = next
            }
        val result = live.value
        if (finished || result != null) onRange(result)
        live.value = null
    }
}
