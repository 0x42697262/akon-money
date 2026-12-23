package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.format.formatRatio
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.feature.insights.R

private const val GROW_MILLIS = 550
private const val GROWTH_LABEL = "growth"
private const val GAUGE_LABEL = "gauge"
private const val TONE_ALPHA = 0.18f
private const val ZONE_ALPHA = 0.45f
private const val HALF = 0.5f
private val BarGap = 3.dp
private val Dash = 4.dp
private val ShortDash = 2.dp
private val MarkerWidth = 4.dp
private val MarkerMargin = 4.dp
private val MarkTop = 8.dp
private val DiamondHalf = 3.dp
private val MinBar = 2.dp
private val FutureHeight = 12.dp
private val LineWidth = 1.dp
private val BarCorner = 2.dp
private val GaugeHeight = 20.dp
private val GaugeTrack = 10.dp
private val GaugeMarkWidth = 4.dp
private val TrackHeight = 12.dp
private val RatioTrackHeight = 8.dp
private val CenterTick = 14.dp
private val LegendSwatch = 10.dp
private val LegendDash = 14.dp

@Immutable
internal class MomentumColors(
    val before: Color,
    val after: Color,
    val buy: Color,
    val other: Color,
    val line: Color,
    val warm: Color,
    val cool: Color,
    val track: Color,
)

@Composable
internal fun momentumColors(): MomentumColors {
    val scheme = MaterialTheme.colorScheme
    return MomentumColors(
        before = scheme.outline,
        after = scheme.primary,
        buy = scheme.onSurface,
        other = scheme.tertiary,
        line = scheme.onSurfaceVariant,
        warm = MaterialTheme.akonColors.warn,
        cool = MaterialTheme.akonColors.good,
        track = scheme.surfaceContainerHighest,
    )
}

@Composable
internal fun toneColor(tone: RatioTone): Color = when (tone) {
    RatioTone.Warm -> momentumColors().warm
    RatioTone.Cool -> momentumColors().cool
    RatioTone.Neutral -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun toneBackground(tone: RatioTone): Color = when (tone) {
    RatioTone.Neutral -> MaterialTheme.colorScheme.surfaceContainerHighest
    else -> toneColor(tone).copy(alpha = TONE_ALPHA)
}

@Composable
internal fun rememberGrowth(): State<Float> {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(GROW_MILLIS, easing = FastOutSlowInEasing),
        label = GROWTH_LABEL,
    )
}

@Composable
internal fun DayBars(
    purchase: PurchaseUi,
    chart: Boolean,
    height: Dp,
    description: String,
    modifier: Modifier = Modifier,
) {
    val colors = momentumColors()
    val growth by rememberGrowth()
    val normal = if (chart) purchase.chartNormal else purchase.stripNormal
    Canvas(modifier = modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val slots = purchase.before.size + purchase.after.size
        if (slots == 0) return@Canvas
        val marker = MarkerWidth.toPx() + MarkerMargin.toPx() * 2
        val gap = BarGap.toPx()
        val barWidth = ((size.width - marker - gap * (slots - 2)) / slots).coerceAtLeast(1f)
        val top = MarkTop.toPx()
        val room = size.height - top
        fun fraction(bar: DayBarUi) = if (chart) bar.chart else bar.strip
        purchase.before.forEachIndexed { index, bar ->
            drawBar(index * (barWidth + gap), barWidth, room, fraction(bar) * growth, colors.before)
        }
        val markerX = purchase.before.size * (barWidth + gap) - gap + MarkerMargin.toPx()
        drawRoundRect(
            color = colors.buy,
            topLeft = Offset(markerX, 0f),
            size = Size(MarkerWidth.toPx(), size.height),
            cornerRadius = CornerRadius(MarkerWidth.toPx() / 2),
        )
        val start = markerX + MarkerWidth.toPx() + MarkerMargin.toPx()
        purchase.after.forEachIndexed { index, bar ->
            val x = start + index * (barWidth + gap)
            if (bar.future) {
                drawFuture(x, barWidth, colors.line)
            } else {
                drawBar(x, barWidth, room, fraction(bar) * growth, colors.after)
            }
            if (bar.otherBig) drawDiamond(Offset(x + barWidth / 2, DiamondHalf.toPx()), colors.other)
        }
        normal?.let { level ->
            val y = size.height - room * level
            drawLine(
                color = colors.line,
                start = Offset(0f, y),
                end = Offset(size.width, y),
                strokeWidth = LineWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(Dash.toPx(), Dash.toPx())),
            )
        }
    }
}

private fun DrawScope.drawBar(x: Float, width: Float, room: Float, fraction: Float, color: Color) {
    val barHeight = maxOf(MinBar.toPx(), room * fraction)
    drawRoundRect(
        color = color,
        topLeft = Offset(x, size.height - barHeight),
        size = Size(width, barHeight),
        cornerRadius = CornerRadius(BarCorner.toPx()),
    )
}

private fun DrawScope.drawFuture(x: Float, width: Float, color: Color) {
    val barHeight = FutureHeight.toPx()
    drawRoundRect(
        color = color,
        topLeft = Offset(x, size.height - barHeight),
        size = Size(width, barHeight),
        cornerRadius = CornerRadius(BarCorner.toPx()),
        style =
        Stroke(
            width = LineWidth.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(ShortDash.toPx(), ShortDash.toPx())),
        ),
    )
}

private fun DrawScope.drawDiamond(center: Offset, color: Color) {
    val half = DiamondHalf.toPx()
    val path =
        Path().apply {
            moveTo(center.x, center.y - half)
            lineTo(center.x + half, center.y)
            lineTo(center.x, center.y + half)
            lineTo(center.x - half, center.y)
            close()
        }
    drawPath(path, color)
}

@Composable
internal fun Gauge(ratio: String, mark: Float, modifier: Modifier = Modifier) {
    val colors = momentumColors()
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    val position by animateFloatAsState(
        targetValue = if (shown) mark else HALF,
        animationSpec = tween(GROW_MILLIS, easing = FastOutSlowInEasing),
        label = GAUGE_LABEL,
    )
    val low = gaugeMark(MomentumReport.QUIETER_AT)
    val high = gaugeMark(MomentumReport.BUSIER_AT)
    val markColor = MaterialTheme.colorScheme.onSurface
    val description = stringResource(R.string.momentum_gauge_description, ratio)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(GaugeHeight)
                .testTag(TestTags.MOMENTUM_GAUGE)
                .semantics { contentDescription = description },
        ) {
            val track = GaugeTrack.toPx()
            val top = (size.height - track) / 2
            val radius = CornerRadius(track / 2)
            drawRoundRect(colors.track, Offset(0f, top), Size(size.width, track), radius)
            drawRoundRect(colors.cool.copy(alpha = ZONE_ALPHA), Offset(0f, top), Size(size.width * low, track), radius)
            drawRoundRect(
                colors.warm.copy(alpha = ZONE_ALPHA),
                Offset(size.width * high, top),
                Size(size.width * (1f - high), track),
                radius,
            )
            val markWidth = GaugeMarkWidth.toPx()
            val x = (size.width * position - markWidth / 2).coerceIn(0f, size.width - markWidth)
            drawRoundRect(markColor, Offset(x, 0f), Size(markWidth, size.height), CornerRadius(markWidth / 2))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MarkerMargin)) {
            GaugeLabel(
                stringResource(
                    R.string.momentum_gauge_quieter,
                    formatRatio(MomentumReport.QUIETER_AT, MomentumConstants.EXACT_RATIO_DECIMALS),
                ),
                TextAlign.Start,
                Modifier.weight(1f),
            )
            GaugeLabel(stringResource(R.string.momentum_gauge_same), TextAlign.Center, Modifier.weight(1f))
            GaugeLabel(
                stringResource(
                    R.string.momentum_gauge_busier,
                    formatRatio(MomentumReport.BUSIER_AT, MomentumConstants.EXACT_RATIO_DECIMALS),
                ),
                TextAlign.End,
                Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun GaugeLabel(text: String, align: TextAlign, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = align,
    )
}

@Composable
internal fun FillTrack(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    val growth by rememberGrowth()
    val trackColor = momentumColors().track
    Canvas(modifier = modifier.height(TrackHeight)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(trackColor, cornerRadius = radius)
        val width = size.width * fraction * growth
        if (width > 0f) drawRoundRect(color, size = Size(width, size.height), cornerRadius = radius)
    }
}

@Composable
internal fun RatioTrack(start: Float, width: Float, color: Color, modifier: Modifier = Modifier) {
    val growth by rememberGrowth()
    val colors = momentumColors()
    Canvas(modifier = modifier.height(CenterTick)) {
        val track = RatioTrackHeight.toPx()
        val top = (size.height - track) / 2
        val radius = CornerRadius(track / 2)
        drawRoundRect(colors.track, Offset(0f, top), Size(size.width, track), radius)
        val fill = size.width * width * growth
        val left = if (start < HALF) size.width * HALF - fill else size.width * start
        if (fill > 0f) drawRoundRect(color, Offset(left, top), Size(fill, track), radius)
        drawLine(
            colors.line,
            Offset(size.width * HALF, 0f),
            Offset(size.width * HALF, size.height),
            strokeWidth = LineWidth.toPx(),
        )
    }
}

@Composable
internal fun LegendSwatch(color: Color, text: String) {
    LegendItem(text) { Box(modifier = Modifier.size(LegendSwatch).background(color, RoundedCornerShape(BarCorner))) }
}

@Composable
internal fun LegendDiamond(color: Color, text: String) {
    LegendItem(text) {
        Text(
            text = stringResource(R.string.momentum_other_mark),
            style = MaterialTheme.typography.labelSmall,
            color = color,
        )
    }
}

@Composable
internal fun LegendDashed(color: Color, text: String) {
    LegendItem(text) {
        Canvas(modifier = Modifier.size(LegendDash, LegendSwatch)) {
            drawLine(
                color = color,
                start = Offset(0f, size.height / 2),
                end = Offset(size.width, size.height / 2),
                strokeWidth = LineWidth.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(ShortDash.toPx(), ShortDash.toPx())),
            )
        }
    }
}

@Composable
internal fun LegendDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(LegendSwatch).background(color, CircleShape))
}

@Composable
private fun LegendItem(text: String, swatch: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(MarkerMargin)) {
        swatch()
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
