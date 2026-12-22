package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.akonColors

private val FullChartHeight = 132.dp
private val CompactChartHeight = 56.dp
private val LineLabelArea = 16.dp
private val LineLabelGap = 2.dp
private val TopRoom = 14.dp
private val CompactTopRoom = 4.dp
private val ThisMonthWidth = 2.5.dp
private val NormalWidth = 1.5.dp
private val ProjectionWidth = 2.dp
private val TodayWidth = 0.5.dp
private val DotRadius = 4.dp
private val SelectedRadius = 4.5.dp
private val SelectedRing = 1.5.dp
private val ProjectionDotRadius = 3.5.dp
private val DashOn = 4.dp
private val DashOff = 4.dp
private val ProjectionDashOn = 5.dp
private val LegendSwatchWidth = 14.dp
private val LegendSwatchHeight = 3.dp
private val LegendGap = 10.dp
private val LegendTopGap = 6.dp
private val LegendRowGap = 2.dp
private val LegendSwatchGap = 4.dp
private const val BAND_ALPHA = 0.16f
private const val LAST_MONTH_ALPHA = 0.6f
private const val HALF_SLOT = 0.5f
private const val SINGLE_SELECTION = 1

@Immutable
data class MonthLine(
    val days: List<SelectableBar>,
    val cumulative: List<Long>,
    val median: List<Long> = emptyList(),
    val low: List<Long> = emptyList(),
    val high: List<Long> = emptyList(),
    val lastMonth: List<Long> = emptyList(),
    val projection: List<Long> = emptyList(),
    val projectionLabel: String? = null,
    val showToday: Boolean = false,
)

@Immutable
private data class LineColors(
    val main: Color,
    val band: Color,
    val normal: Color,
    val lastMonth: Color,
    val projection: Color,
    val alert: Color,
    val ring: Color,
    val label: Color,
)

@Composable
private fun lineColors(): LineColors {
    val scheme = MaterialTheme.colorScheme
    return LineColors(
        main = scheme.primary,
        band = scheme.primary.copy(alpha = BAND_ALPHA),
        normal = scheme.onSurfaceVariant,
        lastMonth = scheme.onSurfaceVariant.copy(alpha = LAST_MONTH_ALPHA),
        projection = MaterialTheme.akonColors.warn,
        alert = scheme.error,
        ring = scheme.surface,
        label = scheme.onSurfaceVariant,
    )
}

@Composable
fun MonthLineChart(
    line: MonthLine,
    selection: BarSelection,
    onSelection: (BarSelection) -> Unit,
    testTagPrefix: String,
    description: String,
    chartTestTag: String,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    mode: ChartSelectMode = LocalChartSelectMode.current,
) {
    val currentDays by rememberUpdatedState(line.days)
    val currentSelection by rememberUpdatedState(selection)
    val currentOnSelection by rememberUpdatedState(onSelection)
    val currentMode by rememberUpdatedState(mode)
    val states = line.days.map { selection.stateOf(it.key) }
    val colors = lineColors()
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.label)
    val todayText = stringResource(R.string.chart_today)
    val tap: (String) -> Unit = { key -> currentOnSelection(currentSelection.tap(key, currentMode)) }
    val height: Dp = if (compact) CompactChartHeight else FullChartHeight
    val labelHeight = labelArea(LineLabelArea, LocalDensity.current.fontScale)
    Column(modifier = modifier.fillMaxWidth()) {
        if (!selection.isEmpty) {
            SelectionRow(line.days, states, selection, testTagPrefix) { currentOnSelection(BarSelection()) }
        }
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(height + labelHeight)
                .pointerInput(Unit) {
                    detectChartGestures(
                        indexAt = { x, width -> ChartSelection.slotAt(x, width, currentDays.size) },
                        onTap = { index ->
                            index?.let(currentDays::getOrNull)?.takeIf { it.enabled }?.let { tap(it.key) }
                        },
                        onScrub = { index ->
                            val day = currentDays.getOrNull(index)?.takeIf { it.enabled }
                            val next = currentSelection.scrub(day?.key)
                            if (next != currentSelection) currentOnSelection(next)
                        },
                    )
                },
        ) {
            Canvas(
                modifier =
                Modifier
                    .fillMaxSize()
                    .semantics { contentDescription = description }
                    .testTag(chartTestTag),
            ) {
                val plot = Plot(this, line, compact, labelHeight.toPx())
                drawBand(plot, line, colors)
                if (!compact) drawGuides(plot, line, colors, measurer, labelStyle, todayText)
                drawSeries(plot, line, colors, compact)
                drawDots(plot, line, states, colors)
                drawAxis(plot, line, measurer, labelStyle)
            }
            BarNodes(line.days, states, testTagPrefix, tap)
        }
        if (!compact) Legend(line, colors)
    }
}

@Composable
private fun SelectionRow(
    days: List<SelectableBar>,
    states: List<BarState>,
    selection: BarSelection,
    testTagPrefix: String,
    onClear: () -> Unit,
) {
    val single =
        states.indexOfFirst { it == BarState.Included }
            .takeIf { it >= 0 && selection.included.size == SINGLE_SELECTION && selection.excluded.isEmpty() }
    Box(modifier = Modifier.fillMaxWidth()) {
        ChartCallout(
            text = single?.let { stringResource(R.string.chart_callout, days[it].title, days[it].amount) },
            center = single?.let { (it + HALF_SLOT) / days.size },
            onClear = onClear,
            testTag = TestTags.CHART_CALLOUT_PREFIX + testTagPrefix,
        )
        ClearChip(
            onClear = onClear,
            modifier = Modifier.align(Alignment.CenterEnd).testTag(TestTags.CHART_CLEAR_PREFIX + testTagPrefix),
        )
    }
}

private class Plot(scope: DrawScope, line: MonthLine, compact: Boolean, labelPx: Float) {
    val count = maxOf(1, line.days.size)
    val slot = scope.size.width / count
    val top = with(scope) { (if (compact) CompactTopRoom else TopRoom).toPx() }
    val bottom = scope.size.height - labelPx
    private val largest =
        listOf(line.cumulative, line.high, line.median, line.lastMonth, line.projection)
            .flatten()
            .maxOrNull()
            ?.takeIf { it > 0 }
            ?: 1L

    fun x(index: Int): Float = (index + HALF_SLOT) * slot

    fun y(value: Long): Float = bottom - value.toFloat() / largest * (bottom - top)
}

private fun polyline(plot: Plot, values: List<Long>, offset: Int = 0): Path = Path().apply {
    values.forEachIndexed { index, value ->
        val point = Offset(plot.x(index + offset), plot.y(value))
        if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y)
    }
}

private fun DrawScope.drawBand(plot: Plot, line: MonthLine, colors: LineColors) {
    if (line.high.isNotEmpty() && line.low.size == line.high.size) {
        val band =
            Path().apply {
                line.high.forEachIndexed { index, value ->
                    if (index == 0) moveTo(plot.x(index), plot.y(value)) else lineTo(plot.x(index), plot.y(value))
                }
                line.low.indices.reversed().forEach { index -> lineTo(plot.x(index), plot.y(line.low[index])) }
                close()
            }
        drawPath(band, colors.band)
    }
}

private fun DrawScope.drawGuides(
    plot: Plot,
    line: MonthLine,
    colors: LineColors,
    measurer: TextMeasurer,
    style: TextStyle,
    todayText: String,
) {
    if (line.median.isNotEmpty()) {
        drawPath(polyline(plot, line.median), colors.normal, style = Stroke(NormalWidth.toPx()))
    }
    if (line.lastMonth.isNotEmpty()) {
        val dash = PathEffect.dashPathEffect(floatArrayOf(DashOn.toPx(), DashOff.toPx()))
        drawPath(
            polyline(plot, line.lastMonth),
            colors.lastMonth,
            style = Stroke(NormalWidth.toPx(), pathEffect = dash),
        )
    }
    if (line.showToday && line.cumulative.isNotEmpty()) {
        val x = plot.x(line.cumulative.lastIndex)
        drawLine(colors.normal, Offset(x, plot.top), Offset(x, plot.bottom), strokeWidth = TodayWidth.toPx())
        val layout = measurer.measure(todayText, style)
        val left = (x - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        val labelTop = plot.bottom + LineLabelGap.toPx()
        val firstEnd = plot.x(0) + layout.size.width
        val lastStart = plot.x(line.days.lastIndex) - layout.size.width
        if (left > firstEnd && left + layout.size.width < lastStart) drawText(layout, topLeft = Offset(left, labelTop))
    }
}

private fun DrawScope.drawSeries(plot: Plot, line: MonthLine, colors: LineColors, compact: Boolean) {
    if (!compact && line.projection.size > 1) {
        val start = line.cumulative.lastIndex.coerceAtLeast(0)
        val dash = PathEffect.dashPathEffect(floatArrayOf(ProjectionDashOn.toPx(), DashOff.toPx()))
        drawPath(
            polyline(plot, line.projection, start),
            colors.projection,
            style = Stroke(ProjectionWidth.toPx(), pathEffect = dash),
        )
        val end = Offset(plot.x(start + line.projection.lastIndex), plot.y(line.projection.last()))
        drawCircle(colors.projection, ProjectionDotRadius.toPx(), end)
    }
    when {
        line.cumulative.size > 1 ->
            drawPath(
                polyline(plot, line.cumulative),
                colors.main,
                style = Stroke(ThisMonthWidth.toPx(), cap = StrokeCap.Round),
            )

        line.cumulative.size == 1 ->
            drawCircle(colors.main, ThisMonthWidth.toPx(), Offset(plot.x(0), plot.y(line.cumulative[0])))
    }
}

private fun DrawScope.drawDots(plot: Plot, line: MonthLine, states: List<BarState>, colors: LineColors) {
    line.cumulative.forEachIndexed { index, value ->
        val center = Offset(plot.x(index), plot.y(value))
        val day = line.days.getOrNull(index) ?: return@forEachIndexed
        when (states.getOrNull(index)) {
            BarState.Included -> {
                drawCircle(colors.ring, SelectedRadius.toPx() + SelectedRing.toPx(), center)
                drawCircle(if (day.tone == BarTone.Alert) colors.alert else colors.main, SelectedRadius.toPx(), center)
            }

            BarState.Excluded -> drawCircle(
                colors.alert,
                SelectedRadius.toPx(),
                center,
                style = Stroke(SelectedRing.toPx()),
            )

            else -> if (day.tone == BarTone.Alert) drawCircle(colors.alert, DotRadius.toPx(), center)
        }
    }
}

private fun DrawScope.drawAxis(plot: Plot, line: MonthLine, measurer: TextMeasurer, style: TextStyle) {
    if (line.days.isEmpty()) return
    val top = plot.bottom + LineLabelGap.toPx()
    listOf(0, line.days.lastIndex).distinct().forEach { index ->
        val layout = measurer.measure(line.days[index].axisLabel, style)
        val left = (plot.x(index) - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        drawText(layout, topLeft = Offset(left, top))
    }
    line.projectionLabel?.takeIf { line.projection.isNotEmpty() }?.let { label ->
        val layout = measurer.measure(label, style)
        val end = line.cumulative.lastIndex.coerceAtLeast(0) + line.projection.lastIndex
        val y = plot.y(line.projection.last())
        val left = (plot.x(end) - layout.size.width - ProjectionDotRadius.toPx() * 2).coerceAtLeast(0f)
        drawText(layout, topLeft = Offset(left, (y - layout.size.height / 2f).coerceAtLeast(0f)))
    }
}

@Composable
private fun Legend(line: MonthLine, colors: LineColors) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(top = LegendTopGap),
        horizontalArrangement = Arrangement.spacedBy(LegendGap),
        verticalArrangement = Arrangement.spacedBy(LegendRowGap),
    ) {
        LegendItem(colors.main, stringResource(R.string.chart_legend_this_month))
        if (line.median.isNotEmpty()) LegendItem(colors.normal, stringResource(R.string.chart_legend_normal))
        if (line.lastMonth.isNotEmpty()) LegendItem(colors.lastMonth, stringResource(R.string.chart_legend_last_month))
        if (line.projection.size > 1) LegendItem(colors.projection, stringResource(R.string.chart_legend_projection))
    }
}

@Composable
private fun LegendItem(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier =
            Modifier
                .padding(end = LegendSwatchGap)
                .size(width = LegendSwatchWidth, height = LegendSwatchHeight)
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
