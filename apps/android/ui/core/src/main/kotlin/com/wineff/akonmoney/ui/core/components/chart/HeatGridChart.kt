package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val HeatLabelWidth = 104.dp
private val HeatCellWidth = 44.dp
private val HeatCellHeight = 28.dp
private val HeatCellGap = 4.dp
private val HeatHeaderLine = 16.dp
private val HeatCorner = 6.dp
private val HeatDotSize = 8.dp
private val HeatDotGap = 6.dp
private const val HEAT_HEADER_LINES = 2
private const val HEAT_MIN_ALPHA = 0.18f
private const val HEAT_MAX_ALPHA = 0.85f
private const val HEAT_SCROLL_END = Int.MAX_VALUE

@Immutable
data class HeatRow(val label: String, val color: Color, val counts: List<Int>)

@Immutable
data class HeatGrid(val columns: List<String>, val groups: List<String?>, val rows: List<HeatRow>)

private class HeatMetrics(val cellWidth: Dp, val cellHeight: Dp, val headerLine: Dp)

@Composable
private fun heatMetrics(): HeatMetrics {
    val fontScale = LocalDensity.current.fontScale
    return HeatMetrics(
        cellWidth = labelArea(HeatCellWidth, fontScale),
        cellHeight = labelArea(HeatCellHeight, fontScale),
        headerLine = labelArea(HeatHeaderLine, fontScale),
    )
}

@Composable
fun HeatGridChart(grid: HeatGrid, description: String, chartTestTag: String, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val hot = scheme.error
    val cold = scheme.surfaceContainerHighest
    val typography = MaterialTheme.typography
    val headStyle = typography.labelSmall.copy(color = scheme.onSurfaceVariant)
    val countStyle = typography.labelSmall.copy(color = scheme.onSurface, fontWeight = FontWeight.Bold)
    val measurer = rememberTextMeasurer()
    val most = remember(grid) { grid.rows.maxOfOrNull { row -> row.counts.maxOrNull() ?: 0 }?.coerceAtLeast(1) ?: 1 }
    val metrics = heatMetrics()
    val header = metrics.headerLine * HEAT_HEADER_LINES
    Row(
        modifier =
        modifier
            .fillMaxWidth()
            .semantics { contentDescription = description }
            .testTag(chartTestTag),
    ) {
        Column(
            modifier = Modifier.width(HeatLabelWidth).padding(top = header),
            verticalArrangement = Arrangement.spacedBy(HeatCellGap),
        ) {
            grid.rows.forEach { row -> HeatLabel(row, metrics.cellHeight) }
        }
        Box(modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState(HEAT_SCROLL_END))) {
            Canvas(
                modifier =
                Modifier.size(
                    width = (metrics.cellWidth + HeatCellGap) * grid.columns.size,
                    height = header + (metrics.cellHeight + HeatCellGap) * grid.rows.size,
                ),
            ) { drawHeat(grid, HeatPaint(measurer, headStyle, countStyle, hot, cold), metrics, most) }
        }
    }
}

private class HeatPaint(
    val measurer: TextMeasurer,
    val head: TextStyle,
    val count: TextStyle,
    val hot: Color,
    val cold: Color,
)

private fun DrawScope.centered(paint: HeatPaint, text: String, style: TextStyle, origin: Offset, box: Size) {
    val layout = paint.measurer.measure(text, style, maxLines = 1)
    drawText(
        layout,
        topLeft =
        Offset(origin.x + (box.width - layout.size.width) / 2, origin.y + (box.height - layout.size.height) / 2),
    )
}

private fun DrawScope.drawHeat(grid: HeatGrid, paint: HeatPaint, metrics: HeatMetrics, most: Int) {
    val cell = Size(metrics.cellWidth.toPx(), metrics.cellHeight.toPx())
    val gap = HeatCellGap.toPx()
    val line = Size(cell.width, metrics.headerLine.toPx())
    grid.columns.forEachIndexed { column, label ->
        val left = column * (cell.width + gap)
        grid.groups.getOrNull(column)?.let { centered(paint, it, paint.head, Offset(left, 0f), line) }
        centered(paint, label, paint.head, Offset(left, line.height), line)
    }
    grid.rows.forEachIndexed { index, row ->
        val top = line.height * HEAT_HEADER_LINES + index * (cell.height + gap)
        row.counts.forEachIndexed { column, count ->
            val origin = Offset(column * (cell.width + gap), top)
            val color =
                if (count <= 0) {
                    paint.cold
                } else {
                    paint.hot.copy(alpha = HEAT_MIN_ALPHA + (HEAT_MAX_ALPHA - HEAT_MIN_ALPHA) * count / most)
                }
            drawRoundRect(color, origin, cell, CornerRadius(HeatCorner.toPx()))
            if (count > 0) centered(paint, count.toString(), paint.count, origin, cell)
        }
    }
}

@Composable
private fun HeatLabel(row: HeatRow, height: Dp) {
    Row(modifier = Modifier.height(height), verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
            Modifier
                .padding(end = HeatDotGap)
                .size(HeatDotSize)
                .clip(CircleShape)
                .background(row.color),
        )
        Text(
            text = row.label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
