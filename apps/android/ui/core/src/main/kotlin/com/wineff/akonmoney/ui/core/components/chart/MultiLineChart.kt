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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.format.formatCompact
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

private val MultiHeight = 200.dp
private val MultiLabelArea = 18.dp
private val MultiLabelGap = 3.dp
private val MultiLabelSpacing = 6.dp
private val MultiTopRoom = 14.dp
private val EdgeInset = 6.dp
private val SeriesWidth = 2.dp
private val SinglePointRadius = 3.dp
private val GuideWidth = 0.5.dp
private val CursorWidth = 1.dp
private val CursorDotRadius = 4.dp
private val TipPadding = 8.dp
private val TipGap = 8.dp
private val TipRowGap = 2.dp
private val TipDotRadius = 4.dp
private val TipDotGap = 6.dp
private val TipValueGap = 12.dp
private val TipCorner = 8.dp
private val TipColumnGap = 12.dp
private val LegendGap = 10.dp
private val LegendTopGap = 6.dp
private val LegendRowGap = 2.dp
private const val GUIDE_ALPHA = 0.25f
private const val TIP_ALPHA = 0.94f
private const val GUIDE_STEPS = 4
private const val TIP_SINGLE_COLUMN_MAX = 4
private const val TIP_COLUMNS = 2
private const val TEN = 10.0
private val NICE_STEPS = listOf(1.0, 1.2, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 8.0, 10.0)

@Immutable
data class LineSeries(val label: String, val color: Color, val values: List<Double>, val valueTexts: List<String>)

@Immutable
data class MultiLine(
    val axisLabels: List<String>,
    val titles: List<String>,
    val series: List<LineSeries>,
    val axisUnit: Long = 1L,
)

@Immutable
private data class MultiColors(val guide: Color, val label: Color, val tip: Color, val tipText: Color)

private class MultiStyles(val axis: TextStyle, val title: TextStyle, val row: TextStyle)

@Composable
fun MultiLineChart(
    line: MultiLine,
    description: String,
    chartTestTag: String,
    selected: Int?,
    onSelect: (Int?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val colors =
        MultiColors(
            guide = scheme.onSurfaceVariant.copy(alpha = GUIDE_ALPHA),
            label = scheme.onSurfaceVariant,
            tip = scheme.surfaceContainerHighest.copy(alpha = TIP_ALPHA),
            tipText = scheme.onSurface,
        )
    val typography = MaterialTheme.typography
    val styles =
        MultiStyles(
            axis = typography.labelSmall.copy(color = colors.label),
            title = typography.labelMedium.copy(color = colors.tipText, fontWeight = FontWeight.SemiBold),
            row = typography.labelMedium.copy(color = colors.tipText),
        )
    val measurer = rememberTextMeasurer()
    val count by rememberUpdatedState(line.axisLabels.size)
    val current by rememberUpdatedState(selected)
    val select by rememberUpdatedState(onSelect)
    val labelHeight = labelArea(MultiLabelArea, LocalDensity.current.fontScale)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(MultiHeight + labelHeight)
                .semantics { contentDescription = description }
                .testTag(chartTestTag)
                .pointerInput(Unit) { scrub({ current }, { select(it) }) { count } },
        ) {
            val plot = MultiPlot(this, line, labelHeight.toPx())
            drawGuides(plot, colors.guide, measurer, styles.axis)
            line.series.forEach { drawSeries(plot, it) }
            drawAxis(plot, line.axisLabels, measurer, styles.axis)
            selected?.takeIf { it in 0 until plot.count }?.let { index ->
                drawCursor(plot, line, index, colors.guide)
                drawTip(plot, line, index, measurer, styles, colors.tip)
            }
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = LegendTopGap),
            horizontalArrangement = Arrangement.spacedBy(LegendGap),
            verticalArrangement = Arrangement.spacedBy(LegendRowGap),
        ) {
            line.series.forEach { ForecastLegendItem(it.color, it.label) }
        }
    }
}

private suspend fun PointerInputScope.scrub(selected: () -> Int?, onSelect: (Int?) -> Unit, count: () -> Int) {
    val inset = EdgeInset.toPx()
    detectChartGestures(
        indexAt = { x, width -> ChartSelection.pointAt(x - inset, width - inset * 2, count()) },
        onTap = { index -> onSelect(index?.takeUnless { it == selected() }) },
        onScrub = { index -> onSelect(index) },
    )
}

object MultiLineScale {
    fun niceTop(largest: Double): Double {
        if (largest <= 0.0 || !largest.isFinite()) return 1.0
        val raw = largest / GUIDE_STEPS
        val magnitude = TEN.pow(floor(log10(raw)))
        val step = NICE_STEPS.first { it * magnitude >= raw } * magnitude
        return step * GUIDE_STEPS
    }

    fun guideLabels(ceiling: Double, unit: Long): List<String> =
        (1..GUIDE_STEPS).map { step -> formatCompact(ceiling * step / GUIDE_STEPS / unit.coerceAtLeast(1L)) }
}

private class MultiPlot(scope: DrawScope, line: MultiLine, labelPx: Float) {
    val count = line.axisLabels.size
    val left = with(scope) { EdgeInset.toPx() }
    val right = scope.size.width - left
    val top = with(scope) { MultiTopRoom.toPx() }
    val bottom = scope.size.height - labelPx
    val ceiling = MultiLineScale.niceTop(line.series.flatMap { it.values }.maxOrNull() ?: 0.0)
    val guideLabels = MultiLineScale.guideLabels(ceiling, line.axisUnit)

    fun x(index: Int): Float = if (count <= 1) (left + right) / 2 else left + (right - left) * index / (count - 1)

    fun y(value: Double): Float = bottom - (value / ceiling).toFloat() * (bottom - top)
}

private fun DrawScope.drawGuides(plot: MultiPlot, color: Color, measurer: TextMeasurer, style: TextStyle) {
    for (step in 0..GUIDE_STEPS) {
        val y = plot.bottom - (plot.bottom - plot.top) * step / GUIDE_STEPS
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = GuideWidth.toPx())
        plot.guideLabels.getOrNull(step - 1)?.let { label ->
            val layout = measurer.measure(label, style)
            drawText(layout, topLeft = Offset(0f, y - layout.size.height))
        }
    }
}

private fun DrawScope.drawSeries(plot: MultiPlot, series: LineSeries) {
    val values = series.values.take(plot.count)
    if (values.size == 1) {
        drawCircle(series.color, SinglePointRadius.toPx(), Offset(plot.x(0), plot.y(values[0])))
        return
    }
    val path =
        Path().apply {
            values.forEachIndexed { index, value ->
                if (index == 0) moveTo(plot.x(index), plot.y(value)) else lineTo(plot.x(index), plot.y(value))
            }
        }
    drawPath(path, series.color, style = Stroke(SeriesWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawAxis(plot: MultiPlot, labels: List<String>, measurer: TextMeasurer, style: TextStyle) {
    val top = plot.bottom + MultiLabelGap.toPx()
    val spacing = MultiLabelSpacing.toPx()
    var lastRight = Float.NEGATIVE_INFINITY
    labels.forEachIndexed { index, label ->
        val layout = measurer.measure(label, style)
        val left = (plot.x(index) - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        if (left >= lastRight + spacing) {
            drawText(layout, topLeft = Offset(left, top))
            lastRight = left + layout.size.width
        }
    }
}

private fun DrawScope.drawCursor(plot: MultiPlot, line: MultiLine, index: Int, color: Color) {
    val x = plot.x(index)
    drawLine(color, Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = CursorWidth.toPx())
    line.series.forEach { series ->
        series.values.getOrNull(index)?.let { drawCircle(series.color, CursorDotRadius.toPx(), Offset(x, plot.y(it))) }
    }
}

private fun DrawScope.drawTip(
    plot: MultiPlot,
    line: MultiLine,
    index: Int,
    measurer: TextMeasurer,
    styles: MultiStyles,
    background: Color,
) {
    val padding = TipPadding.toPx()
    val room = (size.width - padding * 2).toInt().coerceAtLeast(0)
    val title =
        measurer.measure(
            line.titles.getOrElse(index) { line.axisLabels[index] },
            styles.title,
            overflow = TextOverflow.Ellipsis,
            maxLines = 1,
            constraints = Constraints(maxWidth = room),
        )
    val columns = if (line.series.size > TIP_SINGLE_COLUMN_MAX) TIP_COLUMNS else 1
    val cell = ((room - TipColumnGap.toPx() * (columns - 1)) / columns).toInt()
    val rows = tipRows(line, index, measurer, styles.row, cell)
    val perColumn = (rows.size + columns - 1) / columns
    val rowHeight = rows.maxOfOrNull { maxOf(it.name.size.height, it.value.size.height) }?.toFloat() ?: 0f
    val contentWidth =
        if (columns > 1) room.toFloat() else maxOf(title.size.width.toFloat(), rows.maxOfOrNull { it.width } ?: 0f)
    val width = contentWidth + padding * 2
    val height = title.size.height + perColumn * (rowHeight + TipRowGap.toPx()) + padding * 2
    val cursor = plot.x(index)
    val gap = TipGap.toPx()
    val preferred = if (cursor + gap + width <= size.width) cursor + gap else cursor - gap - width
    val left = preferred.coerceIn(0f, maxOf(0f, size.width - width))
    drawRoundRect(background, Offset(left, 0f), Size(width, height), CornerRadius(TipCorner.toPx()))
    drawText(title, topLeft = Offset(left + padding, padding))
    val firstRow = padding + title.size.height + TipRowGap.toPx()
    val cellWidth = if (columns > 1) cell.toFloat() else contentWidth
    rows.forEachIndexed { position, row ->
        val column = position / perColumn
        val x = left + padding + column * (cell + TipColumnGap.toPx())
        val y = firstRow + (position % perColumn) * (rowHeight + TipRowGap.toPx())
        drawTipRow(row, Offset(x, y), cellWidth, rowHeight)
    }
}

private fun DrawScope.tipRows(
    line: MultiLine,
    index: Int,
    measurer: TextMeasurer,
    style: TextStyle,
    cell: Int,
): List<TipRow> {
    val dotSpace = TipDotRadius.toPx() * 2 + TipDotGap.toPx()
    val values = line.series.map { measurer.measure(it.valueTexts.getOrElse(index) { "" }, style) }
    val valueWidth = values.maxOfOrNull { it.size.width } ?: 0
    val nameRoom = (cell - dotSpace - TipValueGap.toPx() - valueWidth).toInt().coerceAtLeast(0)
    return line.series.mapIndexed { position, series ->
        val name =
            measurer.measure(
                series.label,
                style,
                overflow = TextOverflow.Ellipsis,
                maxLines = 1,
                constraints = Constraints(maxWidth = nameRoom),
            )
        TipRow(series.color, name, values[position], dotSpace + name.size.width + TipValueGap.toPx() + valueWidth)
    }
}

private class TipRow(val color: Color, val name: TextLayoutResult, val value: TextLayoutResult, val width: Float)

private fun DrawScope.drawTipRow(row: TipRow, origin: Offset, width: Float, height: Float) {
    val radius = TipDotRadius.toPx()
    drawCircle(row.color, radius, Offset(origin.x + radius, origin.y + height / 2))
    drawText(row.name, topLeft = Offset(origin.x + radius * 2 + TipDotGap.toPx(), origin.y))
    drawText(row.value, topLeft = Offset(origin.x + width - row.value.size.width, origin.y))
}
