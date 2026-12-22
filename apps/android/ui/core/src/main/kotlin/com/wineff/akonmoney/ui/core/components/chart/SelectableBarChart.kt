package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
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
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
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
private const val EXCLUDED_WASH_ALPHA = 0.35f
private val ExcludedBorder = 1.5.dp
private val CalloutRowHeight = 36.dp
private val ClearIconSize = 16.dp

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
    val excludedWash: Color,
)

@Composable
fun SelectableBarChart(
    bars: List<SelectableBar>,
    selection: BarSelection,
    onSelection: (BarSelection) -> Unit,
    labelStyle: ChartLabelStyle,
    testTagPrefix: String,
    modifier: Modifier = Modifier,
    height: Dp = DefaultChartHeight,
    maxValue: Double? = null,
    color: Color = MaterialTheme.colorScheme.primary,
    mode: ChartSelectMode = LocalChartSelectMode.current,
) {
    val currentBars by rememberUpdatedState(bars)
    val currentSelection by rememberUpdatedState(selection)
    val currentOnSelection by rememberUpdatedState(onSelection)
    val currentMode by rememberUpdatedState(mode)
    val states = bars.map { selection.stateOf(it.key) }
    val firstIncluded = states.indexOfFirst { it == BarState.Included }.takeIf { it >= 0 }
    val single = firstIncluded?.takeIf { selection.included.size == 1 && selection.excluded.isEmpty() }
    val colors = barColors(color)
    val labelStyleText = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val labelHeight = labelArea(LabelAreaHeight, LocalDensity.current.fontScale)
    val tap: (String) -> Unit = { key -> currentOnSelection(currentSelection.tap(key, currentMode)) }
    Column(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.fillMaxWidth().heightIn(min = CalloutRowHeight)) {
            ChartCallout(
                text = single?.let { stringResource(R.string.chart_callout, bars[it].title, bars[it].amount) },
                center = single?.let { (it + HALF) / bars.size },
                onClear = { currentOnSelection(BarSelection()) },
                testTag = TestTags.CHART_CALLOUT_PREFIX + testTagPrefix,
            )
            if (!selection.isEmpty) {
                ClearChip(
                    onClear = { currentOnSelection(BarSelection()) },
                    modifier = Modifier.align(Alignment.CenterEnd).testTag(TestTags.CHART_CLEAR_PREFIX + testTagPrefix),
                )
            }
        }
        Box(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(height + labelHeight)
                .pointerInput(Unit) {
                    detectChartGestures(
                        indexAt = { x, width -> ChartSelection.slotAt(x, width, currentBars.size) },
                        onTap = { index ->
                            index?.let(currentBars::getOrNull)?.takeIf { it.enabled }?.let { tap(it.key) }
                        },
                        onScrub = { index ->
                            val bar = currentBars.getOrNull(index)?.takeIf { it.enabled }
                            val next = currentSelection.scrub(bar?.key)
                            if (next != currentSelection) currentOnSelection(next)
                        },
                    )
                },
        ) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val labelPx = labelHeight.toPx()
                drawBars(bars, states, maxValue, colors, labelPx)
                drawLabels(bars, states, firstIncluded, labelStyle, measurer, labelStyleText, colors, labelPx)
            }
            BarNodes(bars, states, testTagPrefix, tap)
        }
    }
}

@Composable
internal fun ClearChip(onClear: () -> Unit, modifier: Modifier = Modifier) {
    AssistChip(
        onClick = onClear,
        modifier = modifier,
        label = { Text(text = stringResource(R.string.chart_clear)) },
        leadingIcon = { Icon(AkonIcons.Close, contentDescription = null, modifier = Modifier.size(ClearIconSize)) },
    )
}

private const val HALF = 0.5f

internal fun labelArea(base: Dp, fontScale: Float): Dp = base * fontScale.coerceAtLeast(1f)

@Composable
private fun barColors(main: Color): BarColors = BarColors(
    main = main,
    alert = MaterialTheme.colorScheme.error,
    dim = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = DIM_ALPHA),
    inactive = MaterialTheme.colorScheme.surfaceVariant,
    muted = MaterialTheme.colorScheme.outline,
    label = MaterialTheme.colorScheme.onSurfaceVariant,
    selectedLabel = MaterialTheme.colorScheme.onSurface,
    excludedWash = MaterialTheme.colorScheme.error.copy(alpha = EXCLUDED_WASH_ALPHA),
)

@Composable
internal fun BarNodes(
    bars: List<SelectableBar>,
    states: List<BarState>,
    testTagPrefix: String,
    onTap: (String) -> Unit,
) {
    Layout(
        content = {
            bars.forEachIndexed { index, bar ->
                val description =
                    when (states[index]) {
                        BarState.Included -> stringResource(R.string.chart_bar_included, bar.title, bar.amount)
                        BarState.Excluded -> stringResource(R.string.chart_bar_excluded, bar.title, bar.amount)
                        BarState.Off -> stringResource(R.string.chart_bar_description, bar.title, bar.amount)
                    }
                Box(
                    modifier =
                    Modifier
                        .semantics(mergeDescendants = true) {
                            contentDescription = description
                            selected = states[index] == BarState.Included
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
        modifier = Modifier.fillMaxWidth().heightIn(min = CalloutHeight),
    ) { measurables, constraints ->
        val placeables = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val rowHeight = maxOf(constraints.minHeight, placeables.maxOfOrNull { it.height } ?: 0)
        layout(constraints.maxWidth, rowHeight) {
            placeables.forEach { placeable ->
                val middle = (center ?: HALF) * constraints.maxWidth
                val x =
                    (middle - placeable.width / 2f).toInt().coerceIn(
                        0,
                        maxOf(0, constraints.maxWidth - placeable.width),
                    )
                placeable.place(x, (rowHeight - placeable.height) / 2)
            }
        }
    }
}

private fun DrawScope.drawBars(
    bars: List<SelectableBar>,
    states: List<BarState>,
    maxValue: Double?,
    colors: BarColors,
    labelPx: Float,
) {
    if (bars.isEmpty()) return
    val largest = (maxValue ?: bars.maxOf { it.value }).takeIf { it > 0 } ?: 1.0
    val barsHeight = size.height - labelPx
    val slot = size.width / bars.size
    val width = minOf(slot - BarGap.toPx(), MaxBarWidth.toPx()).coerceAtLeast(1f)
    val corner = CornerRadius(BarCorner.toPx())
    val anyIncluded = states.any { it == BarState.Included }
    bars.forEachIndexed { index, bar ->
        val fraction = (bar.value / largest).toFloat().coerceIn(0f, 1f)
        val left = index * slot + (slot - width) / 2
        val top = barsHeight - fraction.coerceAtLeast(MIN_BAR_FRACTION) * barsHeight
        val active = bar.enabled && bar.value > 0
        val state = states[index]
        val fill = if (active) colors.fillFor(bar.tone, state, anyIncluded) else colors.inactive
        val shape = topRounded(left, top, left + width, barsHeight, corner)
        drawPath(shape, fill)
        if (state == BarState.Excluded) {
            drawPath(shape, colors.excludedWash)
            drawPath(shape, colors.alert, style = Stroke(ExcludedBorder.toPx()))
        }
        val muted = (bar.mutedValue / largest).toFloat().coerceIn(0f, fraction)
        if (active && muted > 0f) {
            drawRect(colors.muted, Offset(left, barsHeight - muted * barsHeight), Size(width, muted * barsHeight))
        }
    }
}

private fun BarColors.fillFor(tone: BarTone, state: BarState, anyIncluded: Boolean): Color = when {
    state == BarState.Excluded -> dim
    anyIncluded && state != BarState.Included -> dim
    tone == BarTone.Alert -> alert
    tone == BarTone.Dim && !anyIncluded -> dim
    else -> main
}

private fun topRounded(left: Float, top: Float, right: Float, bottom: Float, corner: CornerRadius): Path =
    Path().apply {
        addRoundRect(RoundRect(left, top, right, bottom, corner, corner, CornerRadius.Zero, CornerRadius.Zero))
    }

private fun DrawScope.drawLabels(
    bars: List<SelectableBar>,
    states: List<BarState>,
    selectedIndex: Int?,
    style: ChartLabelStyle,
    measurer: TextMeasurer,
    textStyle: TextStyle,
    colors: BarColors,
    labelPx: Float,
) {
    if (bars.isEmpty()) return
    val slot = size.width / bars.size
    val top = size.height - labelPx + LabelTopGap.toPx()
    ChartLabels.visible(bars.size, selectedIndex, style, size.width.toDp().value).forEach { index ->
        val isSelected = states[index] == BarState.Included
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
