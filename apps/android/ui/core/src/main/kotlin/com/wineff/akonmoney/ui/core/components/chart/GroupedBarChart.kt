package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp

private val GroupedHeight = 132.dp
private val GroupedLabelArea = 18.dp
private val GroupedLabelGap = 3.dp
private val GroupedLabelSpacing = 6.dp
private val GroupedTopRoom = 6.dp
private val BarCorner = 3.dp
private val MaxBarWidth = 14.dp
private val LegendGap = 10.dp
private val LegendTopGap = 6.dp
private val LegendRowGap = 2.dp
private const val SECOND_ALPHA = 0.35f
private const val BAR_SHARE = 0.32f
private const val PAIR_GAP_SHARE = 0.04f
private const val HALF = 0.5f

@Immutable
data class BarGroup(val label: String, val first: Double?, val second: Double?)

@Composable
fun GroupedBarChart(
    groups: List<BarGroup>,
    firstLabel: String,
    secondLabel: String,
    description: String,
    chartTestTag: String,
    modifier: Modifier = Modifier,
    firstColor: Color = MaterialTheme.colorScheme.primary,
    secondColor: Color = MaterialTheme.colorScheme.primary.copy(alpha = SECOND_ALPHA),
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labelHeight = labelArea(GroupedLabelArea, LocalDensity.current.fontScale)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(GroupedHeight + labelHeight)
                .semantics { contentDescription = description }
                .testTag(chartTestTag),
        ) {
            if (groups.isEmpty()) return@Canvas
            val bottom = size.height - labelHeight.toPx()
            val top = GroupedTopRoom.toPx()
            val largest =
                groups.flatMap { listOfNotNull(it.first, it.second) }.maxOrNull()?.takeIf { it > 0 } ?: 1.0
            val slot = size.width / groups.size
            val barWidth = minOf(slot * BAR_SHARE, MaxBarWidth.toPx())
            val gap = slot * PAIR_GAP_SHARE
            groups.forEachIndexed { index, group ->
                val center = (index + HALF) * slot
                val both = group.first != null && group.second != null
                val firstLeft = if (both) center - gap / 2 - barWidth else center - barWidth / 2
                val secondLeft = if (both) center + gap / 2 else center - barWidth / 2
                group.first?.let { drawBar(firstLeft, barWidth, it / largest, top, bottom, firstColor) }
                group.second?.let { drawBar(secondLeft, barWidth, it / largest, top, bottom, secondColor) }
            }
            drawGroupLabels(groups.map { it.label }, slot, bottom, measurer, labelStyle)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = LegendTopGap),
            horizontalArrangement = Arrangement.spacedBy(LegendGap),
            verticalArrangement = Arrangement.spacedBy(LegendRowGap),
        ) {
            ForecastLegendItem(firstColor, firstLabel)
            ForecastLegendItem(secondColor, secondLabel)
        }
    }
}

private fun DrawScope.drawBar(left: Float, width: Float, fraction: Double, top: Float, bottom: Float, color: Color) {
    val height = (bottom - top) * fraction.coerceIn(0.0, 1.0).toFloat()
    if (height <= 0f) return
    drawRoundRect(
        color = color,
        topLeft = Offset(left, bottom - height),
        size = Size(width, height),
        cornerRadius = CornerRadius(BarCorner.toPx()),
    )
}

private fun DrawScope.drawGroupLabels(
    labels: List<String>,
    slot: Float,
    bottom: Float,
    measurer: TextMeasurer,
    style: TextStyle,
) {
    val top = bottom + GroupedLabelGap.toPx()
    val spacing = GroupedLabelSpacing.toPx()
    var lastRight = Float.NEGATIVE_INFINITY
    labels.forEachIndexed { index, label ->
        val layout = measurer.measure(label, style)
        val center = (index + HALF) * slot
        val left = (center - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        if (left >= lastRight + spacing) {
            drawText(layout, topLeft = Offset(left, top))
            lastRight = left + layout.size.width
        }
    }
}
