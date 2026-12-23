package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

private val LaneLabelWidth = 104.dp
private val LaneTrackHeight = 16.dp
private val LaneSpanHeight = 6.dp
private val LaneMinSpan = 3.dp
private val LaneMarkRadius = 5.dp
private val LaneMarkStroke = 2.dp
private val LaneRowGap = 6.dp
private val LaneDotSize = 8.dp
private val LaneDotGap = 6.dp
private val LaneAxisTop = 4.dp
private const val LANE_SPAN_ALPHA = 0.7f

@Immutable
data class LaneSpan(val start: Float, val end: Float)

@Immutable
data class Lane(val label: String, val color: Color, val spans: List<LaneSpan>, val marks: List<Float>)

@Composable
fun LaneChart(
    lanes: List<Lane>,
    startLabel: String,
    endLabel: String,
    description: String,
    chartTestTag: String,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val track = scheme.surfaceContainerHighest
    val mark = scheme.error
    val ring = scheme.surfaceContainer
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .semantics { contentDescription = description }
            .testTag(chartTestTag),
    ) {
        lanes.forEach { lane ->
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = LaneRowGap / 2),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LaneLabel(lane)
                Canvas(modifier = Modifier.weight(1f).height(LaneTrackHeight)) {
                    drawLane(lane, track, mark, ring)
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth().padding(start = LaneLabelWidth, top = LaneAxisTop)) {
            Text(
                text = startLabel,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
            )
            Text(text = endLabel, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun LaneLabel(lane: Lane) {
    Row(modifier = Modifier.width(LaneLabelWidth), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
            Modifier
                .padding(end = LaneDotGap)
                .size(LaneDotSize)
                .clip(CircleShape)
                .background(lane.color),
        )
        Text(
            text = lane.label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun DrawScope.drawLane(lane: Lane, track: Color, mark: Color, ring: Color) {
    drawRoundRect(track, cornerRadius = CornerRadius(size.height / 2))
    val spanHeight = LaneSpanHeight.toPx()
    val spanTop = (size.height - spanHeight) / 2
    val inset = LaneMarkRadius.toPx()
    val usable = size.width - inset * 2
    lane.spans.forEach { span ->
        val left = inset + usable * span.start.coerceIn(0f, 1f)
        val width = maxOf(LaneMinSpan.toPx(), usable * (span.end - span.start).coerceIn(0f, 1f))
        drawRoundRect(
            lane.color.copy(alpha = LANE_SPAN_ALPHA),
            Offset(left, spanTop),
            Size(width, spanHeight),
            CornerRadius(spanHeight / 2),
        )
    }
    lane.marks.forEach { at ->
        val center = Offset(inset + usable * at.coerceIn(0f, 1f), size.height / 2)
        drawCircle(mark, LaneMarkRadius.toPx(), center)
        drawCircle(ring, LaneMarkRadius.toPx(), center, style = Stroke(LaneMarkStroke.toPx()))
    }
}
