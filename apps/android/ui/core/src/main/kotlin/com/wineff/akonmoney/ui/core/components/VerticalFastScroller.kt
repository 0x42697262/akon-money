// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.components

import android.view.ViewConfiguration
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollIndicatorState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.fastFirstOrNull
import androidx.compose.ui.util.fastForEach
import androidx.compose.ui.util.fastMap
import androidx.compose.ui.util.fastMaxBy
import com.wineff.akonmoney.ui.core.components.Scroller.STICKY_HEADER_KEY_PREFIX
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.sample
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Composable
fun VerticalFastScroller(
    listState: LazyListState,
    modifier: Modifier = Modifier,
    thumbAllowed: () -> Boolean = { true },
    thumbColor: Color = MaterialTheme.colorScheme.primary,
    topContentPadding: Dp = Dp.Hairline,
    bottomContentPadding: Dp = Dp.Hairline,
    endContentPadding: Dp = Dp.Hairline,
    thumbLabel: (() -> String?)? = null,
    onThumbDragStarted: () -> Unit = {},
    content: @Composable () -> Unit,
) {
    val position = remember(listState) { ListThumbPosition(listState) }
    FastScrollerLayout(
        modifier = modifier,
        content = content,
        scroller = {
            FastScrollerThumb(
                position = position,
                state = listState,
                thumbAllowed = thumbAllowed,
                thumbColor = thumbColor,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                endContentPadding = endContentPadding,
                horizontalPadding = ThumbHorizontalPadding,
                label = thumbLabel,
                onDragStarted = onThumbDragStarted,
            )
        },
    )
}

@Composable
private fun FastScrollerLayout(modifier: Modifier, content: @Composable () -> Unit, scroller: @Composable () -> Unit) {
    Layout(
        contents = listOf(content, scroller),
        modifier = modifier,
    ) { (contentMeasurables, scrollerMeasurables), constraints ->
        val contentPlaceables = contentMeasurables.fastMap { it.measure(constraints) }
        val contentHeight = contentPlaceables.fastMaxBy { it.height }?.height ?: 0
        val contentWidth = contentPlaceables.fastMaxBy { it.width }?.width ?: 0

        val scrollerConstraints = Constraints(
            maxWidth = constraints.maxWidth,
            minHeight = contentHeight,
            maxHeight = contentHeight,
        )
        val scrollerPlaceables = scrollerMeasurables.fastMap { it.measure(scrollerConstraints) }
        val scrollerWidth = scrollerPlaceables.fastMaxBy { it.width }?.width ?: 0

        layout(contentWidth, contentHeight) {
            contentPlaceables.fastForEach {
                it.place(0, 0)
            }
            scrollerPlaceables.fastForEach {
                it.placeRelative(contentWidth - scrollerWidth, 0)
            }
        }
    }
}

@Composable
private fun FastScrollerThumb(
    position: ThumbPosition,
    state: ScrollableState,
    thumbAllowed: () -> Boolean,
    thumbColor: Color,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    endContentPadding: Dp,
    horizontalPadding: Dp,
    label: (() -> String?)?,
    onDragStarted: () -> Unit,
) {
    val dragStarted by rememberUpdatedState(onDragStarted)
    val dragInteractionSource = remember { MutableInteractionSource() }
    val isThumbDragged by dragInteractionSource.collectIsDraggedAsState()
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val scrolled = remember { scrollEvents() }

    LaunchedEffect(position) {
        snapshotFlow { dragOffsetY }
            .collectLatest { offsetY ->
                if (isThumbDragged) {
                    position.scrollTo(position.proportionAt(offsetY))
                    scrolled.tryEmit(Unit)
                }
            }
    }

    val draggableState =
        rememberDraggableState { delta ->
            dragOffsetY = (dragOffsetY + delta).coerceIn(position.trackTop, position.trackTop + position.trackHeight)
        }
    val alpha = rememberThumbAlpha(scrolled, thumbAllowed)
    val isThumbVisible by remember { derivedStateOf { alpha.value > 0f } }

    Row(
        modifier = Modifier
            .thumbPlacement(
                position = position,
                topContentPadding = topContentPadding,
                bottomContentPadding = bottomContentPadding,
                isThumbDragged = { isThumbDragged },
                dragOffsetY = { dragOffsetY },
                onReveal = { scrolled.tryEmit(Unit) },
            )
            .graphicsLayer { this.alpha = alpha.value },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val text = if (isThumbVisible) label?.invoke() else null
        if (text != null) ThumbLabel(text)
        ThumbBar(
            draggable =
            if (isThumbVisible && !state.isScrollInProgress) {
                Modifier.draggable(
                    interactionSource = dragInteractionSource,
                    orientation = Orientation.Vertical,
                    onDragStarted = {
                        dragOffsetY = position.thumbOffsetY
                        dragStarted()
                    },
                    state = draggableState,
                )
            } else {
                Modifier
            },
            excludeGestures = isThumbVisible && !isThumbDragged && !state.isScrollInProgress,
            thumbColor = thumbColor,
            horizontalPadding = horizontalPadding,
            endContentPadding = endContentPadding,
        )
    }
}

@Composable
private fun ThumbBar(
    draggable: Modifier,
    excludeGestures: Boolean,
    thumbColor: Color,
    horizontalPadding: Dp,
    endContentPadding: Dp,
) {
    Box(
        modifier = draggable
            .then(if (excludeGestures) Modifier.systemGestureExclusion() else Modifier)
            .height(ThumbLength)
            .padding(horizontal = horizontalPadding)
            .padding(end = endContentPadding)
            .width(ThumbThickness)
            .background(color = thumbColor, shape = ThumbShape),
    )
}

@Composable
private fun ThumbLabel(text: String) {
    Surface(
        shape = ThumbLabelShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = ThumbLabelHorizontalPadding, vertical = ThumbLabelVerticalPadding),
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
        )
    }
}

private fun scrollEvents() = MutableSharedFlow<Unit>(
    extraBufferCapacity = 1,
    onBufferOverflow = BufferOverflow.DROP_OLDEST,
)

private fun Modifier.thumbPlacement(
    position: ThumbPosition,
    topContentPadding: Dp,
    bottomContentPadding: Dp,
    isThumbDragged: () -> Boolean,
    dragOffsetY: () -> Float,
    onReveal: () -> Unit,
): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0))
    layout(placeable.width, constraints.maxHeight) {
        val dragged = isThumbDragged()
        val visible =
            position.update(
                contentHeight = constraints.maxHeight,
                topPadding = topContentPadding.toPx(),
                bottomPadding = bottomContentPadding.toPx(),
                thumbHeight = ThumbLength.toPx(),
                isThumbDragged = dragged,
            )
        if (visible) {
            if (position.reveal) onReveal()
            val offsetY = if (dragged) dragOffsetY() else position.thumbOffsetY
            placeable.place(0, offsetY.roundToInt())
        }
    }
}

@Composable
private fun rememberThumbAlpha(
    scrolled: MutableSharedFlow<Unit>,
    thumbAllowed: () -> Boolean,
): Animatable<Float, AnimationVector1D> {
    val alpha = remember { Animatable(0f) }
    LaunchedEffect(scrolled, alpha) {
        scrolled
            .sample(ThumbRevealSampleInterval)
            .collectLatest {
                if (thumbAllowed()) {
                    alpha.snapTo(1f)
                    delay(ScrollBarVisibilityDuration)
                }
                alpha.animateTo(0f, animationSpec = ImmediateFadeOutAnimationSpec)
            }
    }
    return alpha
}

private abstract class ThumbPosition {
    var trackTop = 0f
        private set
    var trackHeight = 0f
        private set
    var thumbOffsetY = 0f
        private set
    var reveal = false
        private set
    protected var scrollRange = 0
        private set
    private var lastScrollOffset = -1

    protected abstract val indicator: ScrollIndicatorState?
    protected abstract val afterContentPadding: Int
    protected abstract val isScrollInProgress: Boolean

    protected abstract suspend fun scrollToOffset(offset: Int)

    fun update(
        contentHeight: Int,
        topPadding: Float,
        bottomPadding: Float,
        thumbHeight: Float,
        isThumbDragged: Boolean,
    ): Boolean {
        reveal = false
        val indicator = indicator
        val measurable =
            indicator != null &&
                indicator.contentSize != Int.MAX_VALUE &&
                indicator.viewportSize != Int.MAX_VALUE &&
                indicator.contentSize > indicator.viewportSize &&
                indicator.scrollOffset != Int.MAX_VALUE
        if (!measurable) return false
        val contentSize = indicator.contentSize
        val viewportSize = indicator.viewportSize
        val scrollOffset = indicator.scrollOffset

        scrollRange = contentSize - viewportSize
        trackTop = topPadding
        trackHeight = (contentHeight - topPadding - bottomPadding - afterContentPadding - thumbHeight)
            .coerceAtLeast(0f)
        if (!isThumbDragged) {
            thumbOffsetY = trackTop + trackHeight * (scrollOffset.toFloat() / scrollRange).coerceIn(0f, 1f)
            reveal = scrollOffset != lastScrollOffset && isScrollInProgress
        }
        lastScrollOffset = scrollOffset
        return true
    }

    fun proportionAt(offsetY: Float): Float {
        if (trackHeight == 0f) return 0f
        return ((offsetY - trackTop) / trackHeight).coerceIn(0f, 1f)
    }

    suspend fun scrollTo(proportion: Float) = scrollToOffset((proportion * scrollRange).roundToInt())
}

private class ListThumbPosition(private val state: LazyListState) : ThumbPosition() {
    override val indicator = MeasuredListScrollIndicatorState(state)
    override val afterContentPadding get() = state.layoutInfo.afterContentPadding
    override val isScrollInProgress get() = state.isScrollInProgress

    override suspend fun scrollToOffset(offset: Int) {
        if (state.layoutInfo.totalItemsCount == 0) return
        val startOffset = if (state.layoutInfo.reverseLayout) scrollRange - offset else offset
        val (index, itemOffset) = indicator.itemAt(startOffset)
        state.scrollToItem(index = index, scrollOffset = itemOffset)
    }
}

private class MeasuredListScrollIndicatorState(private val state: LazyListState) : ScrollIndicatorState {

    private var sizes = IntArray(0)
    private var types = arrayOfNulls<Any>(0)
    private val typeSizes = HashMap<Any?, IntArray>()
    private var measuredSum = 0L
    private var measuredCount = 0
    private var estimatedSize = 0

    private var lastLayoutInfo: LazyListLayoutInfo? = null
    private var _scrollOffset = 0
    private var _contentSize = 0
    private var _viewportSize = 0

    override val scrollOffset: Int get() = sync().let { _scrollOffset }
    override val contentSize: Int get() = sync().let { _contentSize }
    override val viewportSize: Int get() = sync().let { _viewportSize }

    fun itemAt(offset: Int): Pair<Int, Int> {
        sync()
        var start = 0
        for (index in sizes.indices) {
            val size = sizeAt(index)
            if (start + size > offset || index == sizes.lastIndex) return index to (offset - start).coerceAtLeast(0)
            start += size
        }
        return 0 to 0
    }

    private fun sizeAt(index: Int) = sizes[index].takeIf { it != 0 } ?: estimatedSize

    private fun sync() {
        val layoutInfo = state.layoutInfo
        if (layoutInfo === lastLayoutInfo) return
        lastLayoutInfo = layoutInfo

        resize(layoutInfo.totalItemsCount)
        val spacing = layoutInfo.mainAxisItemSpacing
        layoutInfo.visibleItemsInfo.fastForEach { record(it.index, it.size + spacing, it.contentType) }

        estimatedSize = typeSizes.values.maxByOrNull { it[1] }?.takeIf { it[1] > 1 }?.let { it[0] / it[1] } ?: 0

        _viewportSize = layoutInfo.viewportSize.height
        val first = layoutInfo.visibleItemsInfo.fastFirstOrNull { !it.isStickyHeader }
            ?: layoutInfo.visibleItemsInfo.firstOrNull()
        if (first == null || (estimatedSize == 0 && measuredCount < sizes.size)) {
            _contentSize = 0
            _scrollOffset = 0
            return
        }
        val itemsSize = measuredSum + (sizes.size - measuredCount).toLong() * estimatedSize - spacing
        _contentSize = (layoutInfo.beforeContentPadding + itemsSize + layoutInfo.afterContentPadding)
            .coerceAtMost(Int.MAX_VALUE - 1L)
            .toInt()
        var start = 0
        for (index in 0..<first.index) start += sizeAt(index)
        val offset = start - first.offset
        _scrollOffset = if (layoutInfo.reverseLayout) _contentSize - _viewportSize - offset else offset
    }

    private fun resize(count: Int) {
        if (count == sizes.size) return
        for (index in count..<sizes.size) forget(index)
        sizes = sizes.copyOf(count)
        types = types.copyOf(count)
    }

    private fun record(index: Int, size: Int, type: Any?) {
        if (index !in sizes.indices || (sizes[index] == size && types[index] == type)) return
        forget(index)
        sizes[index] = size
        types[index] = type
        typeSizes.getOrPut(type) { IntArray(2) }.let {
            it[0] += size
            it[1]++
        }
        measuredSum += size
        measuredCount++
    }

    private fun forget(index: Int) {
        val size = sizes[index]
        if (size == 0) return
        typeSizes[types[index]]?.let {
            it[0] -= size
            it[1]--
        }
        measuredSum -= size
        measuredCount--
        sizes[index] = 0
    }
}

private val LazyListItemInfo.isStickyHeader: Boolean
    get() = (key as? String)?.startsWith(STICKY_HEADER_KEY_PREFIX) == true

object Scroller {
    const val STICKY_HEADER_KEY_PREFIX = "sticky:"
}

private val ThumbLength = 48.dp
private val ThumbHorizontalPadding = 8.dp
private val ThumbRevealSampleInterval = 100.milliseconds
private val ThumbThickness = 12.dp
private val ThumbShape = RoundedCornerShape(ThumbThickness / 2)
private val ThumbLabelShape = RoundedCornerShape(8.dp)
private val ThumbLabelHorizontalPadding = 10.dp
private val ThumbLabelVerticalPadding = 4.dp
private val ScrollBarVisibilityDuration = 2.seconds
private val ImmediateFadeOutAnimationSpec = tween<Float>(
    durationMillis = ViewConfiguration.getScrollBarFadeDuration(),
)
