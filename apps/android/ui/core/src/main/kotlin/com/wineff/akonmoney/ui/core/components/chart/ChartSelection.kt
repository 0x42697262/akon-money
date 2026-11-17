package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.PointerInputScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

object ChartSelection {
    fun tap(selected: String?, tapped: String?): String? = tapped?.takeIf { it != selected }

    fun scrub(selected: String?, under: String?): String? = under ?: selected

    fun slotAt(x: Float, width: Float, count: Int): Int? =
        if (count <= 0 || width <= 0f) null else (x / width * count).toInt().coerceIn(0, count - 1)

    fun pointAt(x: Float, width: Float, count: Int): Int? = when {
        count <= 0 || width <= 0f -> null
        count == 1 -> 0
        else -> (x / width * (count - 1)).roundToInt().coerceIn(0, count - 1)
    }
}

suspend fun PointerInputScope.detectChartGestures(
    indexAt: (x: Float, width: Float) -> Int?,
    onTap: (Int?) -> Unit,
    onScrub: (Int) -> Unit,
) = coroutineScope {
    launch {
        detectTapGestures(onTap = { offset -> onTap(indexAt(offset.x, size.width.toFloat())) })
    }
    launch {
        detectHorizontalDragGestures(
            onDragStart = { offset -> indexAt(offset.x, size.width.toFloat())?.let(onScrub) },
            onHorizontalDrag = { change, _ ->
                change.consume()
                indexAt(change.position.x, size.width.toFloat())?.let(onScrub)
            },
        )
    }
}
