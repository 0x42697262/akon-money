package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import kotlin.math.roundToInt

private val DefaultChartHeight = 96.dp
private val LabelAreaHeight = 18.dp
private val LabelTopGap = 4.dp
private val BarGap = 2.dp
private val MaxBarWidth = 40.dp
private val BarCorner = 3.dp
private val CalloutHeight = 28.dp
private val CalloutShape = RoundedCornerShape(8.dp)
private val CalloutPaddingH = 8.dp
private val CalloutPaddingV = 4.dp
private const val MIN_BAR_FRACTION = 0.03f
private const val DIM_ALPHA = 0.25f

enum class BarTone { Normal, Alert, Dim }

@Immutable
data class SelectableBar(
    val key: String,
    val value: Double,
    val axisLabel: String,
    val title: String,
    val amount: String,
    val tone: BarTone = BarTone.Normal,
    val mutedValue: Double = 0.0,
    val enabled: Boolean = true,
)

@Immutable
private data class BarColors(
    val main: Color,
    val alert: Color,
    val dim: Color,
    val inactive: Color,
    val muted: Color,
    val label: Color,
    val selectedLabel: Color,
)

@Composable
fun SelectableBarChart(
    bars: List<SelectableBar>,
    selectedKey: String?,
    onSelect: (String?) -> Unit,
    labelStyle: ChartLabelStyle,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    height: Dp = DefaultChartHeight,
    maxValue: Double? = null,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val currentBars by rememberUpdatedState(bars)
    val currentSelected by rememberUpdatedState(selectedKey)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val selectedIndex = bars.indexOfFirst { it.key == selectedKey }.takeIf { it >= 0 }
    val colors = barColors(color)
    val labelStyleText = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    Column(modifier = modifier.fillMaxWidth()) {
        ChartCallout(
            text = selectedIndex?.let { stringResource(R.string.chart_callout, bars[it].title, bars[it].amount) },
            center = selectedIndex?.let { (it + HALF) / bars.size },
            onClear = { currentOnSelect(null) },
            testTag = TestTags.CHART_CALLOUT_PREFIX + testTagPrefix,
        )
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(height + LabelAreaHeight)
                .pointerInput(Unit) {
                    detectChartGestures(
                        indexAt = { x, width -> ChartSelection.slotAt(x, width, currentBars.size) },
                        onTap = { index ->
                            val bar = index?.let(currentBars::getOrNull)?.takeIf { it.enabled }
                            currentOnSelect(ChartSelection.tap(currentSelected, bar?.key))
                        },
                        onScrub = { index ->
                            val bar = currentBars.getOrNull(index)?.takeIf { it.enabled }
                            val next = ChartSelection.scrub(currentSelected, bar?.key)
                            if (next != currentSelected) currentOnSelect(next)
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawBars(bars, selectedIndex, maxValue, colors)
                drawLabels(bars, selectedIndex, labelStyle, measurer, labelStyleText, colors)
            }
            BarNodes(bars, selectedKey, testTagPrefix) { key ->
                currentOnSelect(ChartSelection.tap(currentSelected, key))
            }
        }
    }
}

private const val HALF = 0.5f

@Composable
private fun barColors(main: Color): BarColors = BarColors(
    main = main,
    alert = MaterialTheme.colorScheme.error,
    dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DIM_ALPHA),
    inactive = MaterialTheme.colorScheme.surfaceVariant,
    muted = MaterialTheme.colorScheme.outline,
    label = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedLabel = MaterialTheme.colorScheme.onSurface,
)

@Composable
private fun BarNodes(bars: List<SelectableBar>, selectedKey: String?, testTagPrefix: String, onTap: (String) -> Unit) {
    Layout(
        content = {
            bars.forEach { bar ->
                val description = stringResource(R.string.chart_bar_description, bar.title, bar.amount)
                Box(
                    modifier =
                    Modifier
                        .semantics(mergeDescendants = true) {
                            contentDescription = description
                            selected = bar.key == selectedKey
                            if (bar.enabled) {
                                onClick {
                                    onTap(bar.key)
                                    true
                                }
                            }
                        }
                        .testTag(testTagPrefix + bar.key),
                )
            }
        },
        modifier = Modifier.fillMaxSize(),
    ) { measurables, constraints ->
        val slot = constraints.maxWidth.toFloat() / maxOf(1, measurables.size)
        val edges = (0..measurables.size).map { (it * slot).roundToInt() }
        val placeables =
            measurables.mapIndexed { index, measurable ->
                val width = edges[index + 1] - edges[index]
                measurable.measure(Constraints.fixed(width, constraints.maxHeight))
            }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEachIndexed { index, placeable -> placeable.place(edges[index], 0) }
        }
    }
}

@Composable
fun ChartCallout(text: String?, center: Float?, onClear: () -> Unit, testTag: String) {
    Layout(
        content = {
            if (text != null) {
                Text(
                    text = text,
                    modifier =
                    Modifier
                        .clip(CalloutShape)
                        .background(MaterialTheme.colorScheme.secondaryContainer)
                        .clickable(onClick = onClear)
                        .padding(horizontal = CalloutPaddingH, vertical = CalloutPaddingV)
                        .testTag(testTag),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                )
            }
        },
        modifier = Modifier.fillMaxWidth().height(CalloutHeight),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        layout(constraints.maxWidth, constraints.maxHeight) {
            placeables.forEach { placeable ->
                val middle = (center ?: HALF) * constraints.maxWidth
                val x =
                    (middle - placeable.width / 2f).toInt().coerceIn(
                        0,
                        maxOf(0, constraints.maxWidth - placeable.width),
                    )
                placeable.place(x, (constraints.maxHeight - placeable.height) / 2)
            }
        }
    }
}

private fun DrawScope.drawBars(bars: List<SelectableBar>, selectedIndex: Int?, maxValue: Double?, colors: BarColors) {
    if (bars.isEmpty()) return
    val largest = (maxValue ?: bars.maxOf { it.value }).takeIf { it > 0 } ?: 1.0
    val barsHeight = size.height - LabelAreaHeight.toPx()
    val slot = size.width / bars.size
    val width = minOf(slot - BarGap.toPx(), MaxBarWidth.toPx()).coerceAtLeast(1f)
    val corner = CornerRadius(BarCorner.toPx())
    bars.forEachIndexed { index, bar ->
        val fraction = (bar.value / largest).toFloat().coerceIn(0f, 1f)
        val left = index * slot + (slot - width) / 2
        val top = barsHeight - fraction.coerceAtLeast(MIN_BAR_FRACTION) * barsHeight
        val active = bar.enabled && bar.value > 0
        val fill =
            when {
                !active -> colors.inactive
                selectedIndex != null && index != selectedIndex -> colors.dim
                bar.tone == BarTone.Alert -> colors.alert
                bar.tone == BarTone.Dim && selectedIndex == null -> colors.dim
                else -> colors.main
            }
        drawPath(topRounded(left, top, left + width, barsHeight, corner), fill)
        val muted = (bar.mutedValue / largest).toFloat().coerceIn(0f, fraction)
        if (active && muted > 0f) {
            drawRect(colors.muted, Offset(left, barsHeight - muted * barsHeight), Size(width, muted * barsHeight))
        }
    }
}

private fun topRounded(left: Float, top: Float, right: Float, bottom: Float, corner: CornerRadius): Path =
    Path().apply {
        addRoundRect(RoundRect(left, top, right, bottom, corner, corner, CornerRadius.Zero, CornerRadius.Zero))
    }

private fun DrawScope.drawLabels(
    bars: List<SelectableBar>,
    selectedIndex: Int?,
    style: ChartLabelStyle,
    measurer: TextMeasurer,
    textStyle: TextStyle,
    colors: BarColors,
) {
    if (bars.isEmpty()) return
    val slot = size.width / bars.size
    val top = size.height - LabelAreaHeight.toPx() + LabelTopGap.toPx()
    ChartLabels.visible(bars.size, selectedIndex, style, size.width.toDp().value).forEach { index ->
        val isSelected = index == selectedIndex
        val layout =
            measurer.measure(
                bars[index].axisLabel,
                textStyle.copy(
                    color = if (isSelected) colors.selectedLabel else colors.label,
                    fontWeight = if (isSelected) FontWeight.Bold else textStyle.fontWeight,
                ),
            )
        val x =
            (index * slot + slot / 2 - layout.size.width / 2f).coerceIn(0f, maxOf(0f, size.width - layout.size.width))
        drawText(layout, topLeft = Offset(x, top))
    }
}
