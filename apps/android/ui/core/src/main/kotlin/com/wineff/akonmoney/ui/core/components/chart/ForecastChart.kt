package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.theme.akonColors

private val ForecastHeight = 168.dp
private val ForecastLabelArea = 18.dp
private val ForecastLabelGap = 3.dp
private val ForecastLabelSpacing = 6.dp
private val ForecastTopRoom = 10.dp
private val ActualWidth = 2.5.dp
private val ReferenceWidth = 1.5.dp
private val ProjectionWidth = 2.dp
private val GuideWidth = 0.5.dp
private val EndDotRadius = 3.5.dp
private val DashOn = 5.dp
private val DashOff = 4.dp
private val SwatchWidth = 14.dp
private val SwatchHeight = 3.dp
private val SwatchGap = 4.dp
private val LegendGap = 10.dp
private val LegendTopGap = 6.dp
private val LegendRowGap = 2.dp
private const val BAND_ALPHA = 0.16f
private const val GUIDE_ALPHA = 0.25f
private const val GUIDE_STEPS = 4
private const val HALF_SLOT = 0.5f

@Immutable
data class ForecastLine(
    val labels: List<String>,
    val actual: List<Double?>,
    val reference: List<Double?> = emptyList(),
    val projection: List<Double?> = emptyList(),
    val low: List<Double?> = emptyList(),
    val high: List<Double?> = emptyList(),
)

@Immutable
data class ForecastLegend(
    val actual: String,
    val reference: String? = null,
    val projection: String? = null,
    val band: String? = null,
)

@Immutable
private data class ForecastColors(
    val actual: Color,
    val reference: Color,
    val projection: Color,
    val band: Color,
    val guide: Color,
)

@Composable
private fun forecastColors(): ForecastColors {
    val scheme = MaterialTheme.colorScheme
    return ForecastColors(
        actual = scheme.primary,
        reference = scheme.onSurfaceVariant,
        projection = MaterialTheme.akonColors.warn,
        band = scheme.primary.copy(alpha = BAND_ALPHA),
        guide = scheme.onSurfaceVariant.copy(alpha = GUIDE_ALPHA),
    )
}

@Composable
fun ForecastChart(
    line: ForecastLine,
    legend: ForecastLegend,
    description: String,
    chartTestTag: String,
    modifier: Modifier = Modifier,
) {
    val colors = forecastColors()
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = MaterialTheme.colorScheme.onSurfaceVariant)
    val labelHeight = labelArea(ForecastLabelArea, LocalDensity.current.fontScale)
    Column(modifier = modifier.fillMaxWidth()) {
        Canvas(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(ForecastHeight + labelHeight)
                .semantics { contentDescription = description }
                .testTag(chartTestTag),
        ) {
            val plot = ForecastPlot(this, line, labelHeight.toPx())
            drawGuides(plot, colors.guide)
            drawBand(plot, line, colors.band)
            drawRuns(plot, line.reference, colors.reference, Stroke(ReferenceWidth.toPx(), pathEffect = dash()))
            drawRuns(plot, line.projection, colors.projection, Stroke(ProjectionWidth.toPx(), pathEffect = dash()))
            line.projection.indexOfLast { it != null }.takeIf { it >= 0 }?.let { last ->
                drawCircle(colors.projection, EndDotRadius.toPx(), Offset(plot.x(last), plot.y(line.projection[last])))
            }
            drawRuns(plot, line.actual, colors.actual, Stroke(ActualWidth.toPx(), cap = StrokeCap.Round))
            drawLabels(plot, line.labels, measurer, labelStyle)
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(top = LegendTopGap),
            horizontalArrangement = Arrangement.spacedBy(LegendGap),
            verticalArrangement = Arrangement.spacedBy(LegendRowGap),
        ) {
            ForecastLegendItem(colors.actual, legend.actual)
            legend.reference?.let { ForecastLegendItem(colors.reference, it) }
            legend.projection?.let { ForecastLegendItem(colors.projection, it) }
            legend.band?.let { ForecastLegendItem(colors.band, it) }
        }
    }
}

private fun DrawScope.dash(): PathEffect = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx()))

private class ForecastPlot(scope: DrawScope, line: ForecastLine, labelPx: Float) {
    val count =
        maxOf(1, line.labels.size, line.actual.size, line.reference.size, line.projection.size, line.high.size)
    val slot = scope.size.width / count
    val top = with(scope) { ForecastTopRoom.toPx() }
    val bottom = scope.size.height - labelPx
    private val largest =
        listOf(line.actual, line.reference, line.projection, line.high)
            .flatten()
            .filterNotNull()
            .maxOrNull()
            ?.takeIf { it > 0 }
            ?: 1.0

    fun x(index: Int): Float = (index + HALF_SLOT) * slot

    fun y(value: Double?): Float = bottom - ((value ?: 0.0) / largest).toFloat() * (bottom - top)
}

private fun DrawScope.drawGuides(plot: ForecastPlot, color: Color) {
    for (step in 0..GUIDE_STEPS) {
        val y = plot.bottom - (plot.bottom - plot.top) * step / GUIDE_STEPS
        drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = GuideWidth.toPx())
    }
}

private fun DrawScope.drawBand(plot: ForecastPlot, line: ForecastLine, color: Color) {
    val indexes = line.high.indices.filter { line.high[it] != null && line.low.getOrNull(it) != null }
    if (indexes.size < 2) return
    val band =
        Path().apply {
            indexes.forEachIndexed { position, index ->
                val point = Offset(plot.x(index), plot.y(line.high[index]))
                if (position == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
            }
            indexes.reversed().forEach { index -> lineTo(plot.x(index), plot.y(line.low[index])) }
            close()
        }
    drawPath(band, color)
}

private fun DrawScope.drawRuns(plot: ForecastPlot, values: List<Double?>, color: Color, stroke: Stroke) {
    var path: Path? = null
    var points = 0
    fun flush() {
        path?.takeIf { points > 1 }?.let { drawPath(it, color, style = stroke) }
        path = null
        points = 0
    }
    values.forEachIndexed { index, value ->
        if (value == null) {
            flush()
            return@forEachIndexed
        }
        val x = plot.x(index)
        val y = plot.y(value)
        val current = path ?: Path().also { path = it }
        if (points == 0) current.moveTo(x, y) else current.lineTo(x, y)
        points++
    }
    flush()
}

private fun DrawScope.drawLabels(plot: ForecastPlot, labels: List<String>, measurer: TextMeasurer, style: TextStyle) {
    val top = plot.bottom + ForecastLabelGap.toPx()
    val spacing = ForecastLabelSpacing.toPx()
    var lastRight = Float.NEGATIVE_INFINITY
    labels.forEachIndexed { index, label ->
        if (label.isBlank()) return@forEachIndexed
        val layout = measurer.measure(label, style)
        val left = (plot.x(index) - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        if (left >= lastRight + spacing) {
            drawText(layout, topLeft = Offset(left, top))
            lastRight = left + layout.size.width
        }
    }
}

@Composable
internal fun ForecastLegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
            Modifier
                .padding(end = SwatchGap)
                .size(width = SwatchWidth, height = SwatchHeight)
                .background(color),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}
