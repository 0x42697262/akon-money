package com.wineff.akonmoney.ui.feature.home

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.abs

private val FlingVelocity = 600.dp
private const val COMMIT_FRACTION = 0.35f
private const val BOUND_RESISTANCE = 0.3f
private const val MAX_BOUND_FRACTION = 0.15f
private const val SETTLE_STIFFNESS = 500f

internal enum class MonthStep { Previous, Next }

@Stable
internal class MonthStepper {
    var target: MonthSwipe? = null

    fun step(step: MonthStep, fallback: () -> Unit) {
        if (target?.step(step) != true) fallback()
    }
}

@Stable
internal class MonthSwipe(private val scope: CoroutineScope, val hasPrevious: Boolean, val hasNext: Boolean) {
    val offset = mutableFloatStateOf(0f)
    var width = 0f
    var onPrevious: () -> Unit = {}
    var onNext: () -> Unit = {}
    private var settling: Job? = null
    private var committed = false

    fun drag(delta: Float) {
        if (committed || width <= 0f) return
        settling?.cancel()
        val proposed = offset.floatValue + delta
        val allowed = (proposed < 0f && hasNext) || (proposed > 0f && hasPrevious)
        offset.floatValue =
            if (allowed) {
                proposed.coerceIn(-width, width)
            } else {
                val bound = width * MAX_BOUND_FRACTION
                (offset.floatValue + delta * BOUND_RESISTANCE).coerceIn(-bound, bound)
            }
    }

    fun release(velocity: Float, flingThreshold: Float) {
        if (committed) return
        val value = offset.floatValue
        val commit = width * COMMIT_FRACTION
        val step =
            when {
                value < 0f && hasNext && (-value > commit || velocity < -flingThreshold) &&
                    velocity <= flingThreshold -> MonthStep.Next

                value > 0f && hasPrevious && (value > commit || velocity > flingThreshold) &&
                    velocity >= -flingThreshold -> MonthStep.Previous

                else -> null
            }
        settle(step)
    }

    fun step(step: MonthStep): Boolean {
        val allowed = if (step == MonthStep.Next) hasNext else hasPrevious
        if (!allowed || committed || width <= 0f) return false
        settle(step)
        return true
    }

    private fun settle(step: MonthStep?) {
        settling?.cancel()
        val target =
            when (step) {
                MonthStep.Next -> -width
                MonthStep.Previous -> width
                null -> 0f
            }
        committed = step != null
        settling =
            scope.launch {
                animate(
                    initialValue = offset.floatValue,
                    targetValue = target,
                    animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = SETTLE_STIFFNESS),
                ) { value, _ -> offset.floatValue = value }
                when (step) {
                    MonthStep.Next -> onNext()
                    MonthStep.Previous -> onPrevious()
                    null -> Unit
                }
            }
    }
}

@Composable
internal fun Modifier.monthSwipe(swipe: MonthSwipe): Modifier {
    val current by rememberUpdatedState(swipe)
    return pointerInput(Unit) {
        val tracker = VelocityTracker()
        val fling = FlingVelocity.toPx()
        detectHorizontalDragGestures(
            onDragStart = { tracker.resetTracking() },
            onDragEnd = { current.release(tracker.calculateVelocity().x, fling) },
            onDragCancel = { current.release(0f, fling) },
            onHorizontalDrag = { change, amount ->
                change.consume()
                tracker.addPosition(change.uptimeMillis, change.position)
                current.drag(amount)
            },
        )
    }
}

internal fun neighborDirection(offset: Float): Int = when {
    abs(offset) == 0f -> 0
    offset < 0f -> -1
    else -> 1
}
