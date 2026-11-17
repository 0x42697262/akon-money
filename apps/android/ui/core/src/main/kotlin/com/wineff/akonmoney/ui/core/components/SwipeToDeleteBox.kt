package com.wineff.akonmoney.ui.core.components

import androidx.compose.animation.core.animate
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.input.pointer.util.addPointerInputChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

val LocalSwipeDelete = staticCompositionLocalOf { SwipeDelete.Left }

const val SWIPE_DELETE_FRACTION = 0.5f
const val SWIPE_CANCEL_WIDTHS_PER_SECOND = 3f
const val SWIPE_HORIZONTAL_DOMINANCE = 2f

enum class SwipeOutcome { Delete, Settle }

fun swipeOutcome(progress: Float, widthsPerSecond: Float): SwipeOutcome =
    if (progress >= SWIPE_DELETE_FRACTION && widthsPerSecond > -SWIPE_CANCEL_WIDTHS_PER_SECOND) {
        SwipeOutcome.Delete
    } else {
        SwipeOutcome.Settle
    }

fun claimsRow(dx: Float, dy: Float, slop: Float): Boolean =
    abs(dx) > slop && abs(dx) > abs(dy) * SWIPE_HORIZONTAL_DOMINANCE

fun SwipeDelete.deleteDirection(layoutDirection: LayoutDirection): SwipeToDismissBoxValue? {
    val leftIsEndToStart = layoutDirection == LayoutDirection.Ltr
    return when (this) {
        SwipeDelete.Off -> null

        SwipeDelete.Left ->
            if (leftIsEndToStart) SwipeToDismissBoxValue.EndToStart else SwipeToDismissBoxValue.StartToEnd

        SwipeDelete.Right ->
            if (leftIsEndToStart) SwipeToDismissBoxValue.StartToEnd else SwipeToDismissBoxValue.EndToStart
    }
}

fun deletes(deleteDirection: SwipeToDismissBoxValue?, dismissed: SwipeToDismissBoxValue): Boolean =
    deleteDirection != null && dismissed == deleteDirection

private fun dismissedValue(offset: Float, layoutDirection: LayoutDirection): SwipeToDismissBoxValue {
    val towardEnd = (offset > 0f) == (layoutDirection == LayoutDirection.Ltr)
    return if (towardEnd) SwipeToDismissBoxValue.StartToEnd else SwipeToDismissBoxValue.EndToStart
}

private fun clampOffset(value: Float, sign: Float, limit: Float): Float =
    if (sign > 0f) value.coerceIn(0f, limit) else value.coerceIn(-limit, 0f)

private fun physicalSign(direction: SwipeToDismissBoxValue, layoutDirection: LayoutDirection): Float {
    val towardEnd = direction == SwipeToDismissBoxValue.StartToEnd
    return if (towardEnd == (layoutDirection == LayoutDirection.Ltr)) 1f else -1f
}

@Composable
fun SwipeToDeleteBox(
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    swipe: SwipeDelete = LocalSwipeDelete.current,
    content: @Composable () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val deleteDirection = swipe.deleteDirection(layoutDirection)
    if (deleteDirection == null) {
        Box(modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background)) { content() }
        return
    }
    val sign = physicalSign(deleteDirection, layoutDirection)
    var offset by remember { mutableFloatStateOf(0f) }
    var width by remember { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val currentOnDelete by rememberUpdatedState(onDelete)
    val release: (Float) -> Unit = { velocity ->
        scope.launch {
            val full = width.toFloat().coerceAtLeast(1f)
            val outcome = swipeOutcome(offset * sign / full, velocity * sign / full)
            if (outcome == SwipeOutcome.Delete && deletes(deleteDirection, dismissedValue(offset, layoutDirection))) {
                animate(offset, sign * full) { value, _ -> offset = value }
                currentOnDelete()
            } else {
                animate(offset, 0f) { value, _ -> offset = value }
            }
        }
    }
    Box(
        modifier =
        modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width }
            .pointerInput(sign) {
                detectRowSwipe(
                    onDrag = { delta -> offset = clampOffset(offset + delta, sign, width.toFloat()) },
                    onEnd = release,
                )
            },
    ) {
        if (offset != 0f) DeleteBackground(sign, Modifier.matchParentSize())
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .absoluteOffset { IntOffset(offset.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.background),
        ) { content() }
    }
}

@Composable
private fun DeleteBackground(sign: Float, modifier: Modifier = Modifier) {
    Row(
        modifier =
        modifier
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = MaterialTheme.padding.large),
        horizontalArrangement = if (sign > 0f) Arrangement.Absolute.Left else Arrangement.Absolute.Right,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = AkonIcons.Delete,
            contentDescription = stringResource(R.string.action_delete),
            tint = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

private enum class Phase { Waiting, Dragging, Done }

private suspend fun PointerInputScope.detectRowSwipe(onDrag: (Float) -> Unit, onEnd: (Float) -> Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val slop = viewConfiguration.touchSlop
        val tracker = VelocityTracker()
        tracker.addPointerInputChange(down)
        var total = Offset.Zero
        var phase = Phase.Waiting
        while (phase != Phase.Done) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
            phase =
                when {
                    change == null -> Phase.Done

                    !change.pressed || change.isConsumed -> {
                        val velocity = if (change.pressed) 0f else tracker.calculateVelocity().x
                        if (phase == Phase.Dragging) onEnd(velocity)
                        Phase.Done
                    }

                    phase == Phase.Dragging -> {
                        tracker.addPointerInputChange(change)
                        val delta = change.positionChange().x
                        change.consume()
                        onDrag(delta)
                        Phase.Dragging
                    }

                    else -> {
                        tracker.addPointerInputChange(change)
                        total += change.positionChange()
                        when {
                            claimsRow(total.x, total.y, slop) -> {
                                change.consume()
                                onDrag(total.x - slop * sign(total.x))
                                Phase.Dragging
                            }

                            abs(total.y) > slop -> Phase.Done

                            else -> Phase.Waiting
                        }
                    }
                }
        }
    }
}
