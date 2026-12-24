package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.chart.MonthAxis
import com.wineff.akonmoney.ui.core.theme.padding
import java.time.DayOfWeek
import java.time.YearMonth

private const val GROW_MILLIS = 550
private const val BAR_STEP_MILLIS = 25
private const val TRACK_STEP_MILLIS = 35
private const val CELL_STEP_MILLIS = 18
private const val ENTRANCE_LABEL = "impulse_entrance"
private const val FIT_MARGIN = 0.92f
private const val STACK_SHARE = 0.5f
private val ChartHeight = 110.dp
private val MaxSlot = 56.dp
private val BarGap = 4.dp
private val MinBar = 2.dp
private val BarCorner = 4.dp
private val SelectedBorder = 2.dp
private val TrackHeight = 10.dp
private val CellHeight = 34.dp
private val CellGap = 4.dp
private val CellCorner = 6.dp
private val AxisTop = 6.dp

@Composable
internal fun rememberEntrance(index: Int, stepMillis: Int): State<Float> {
    var shown by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { shown = true }
    return animateFloatAsState(
        targetValue = if (shown) 1f else 0f,
        animationSpec = tween(GROW_MILLIS, delayMillis = index * stepMillis, easing = FastOutSlowInEasing),
        label = ENTRANCE_LABEL,
    )
}

@Composable
internal fun FillTrack(fraction: Float, color: Color, index: Int, modifier: Modifier = Modifier) {
    val growth by rememberEntrance(index, TRACK_STEP_MILLIS)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Canvas(modifier = modifier.height(TrackHeight)) {
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        val width = size.width * fraction * growth
        if (width > 0f) drawRoundRect(color, size = Size(width, size.height), cornerRadius = radius)
    }
}

@Composable
internal fun MonthBars(
    months: List<MonthBarUi>,
    selected: YearMonth?,
    describe: @Composable (MonthBarUi) -> String,
    onMonth: (YearMonth) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    Column(modifier = modifier.widthIn(max = MaxSlot * months.size.coerceAtLeast(1)).fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(ChartHeight),
            horizontalArrangement = Arrangement.spacedBy(BarGap),
            verticalAlignment = Alignment.Bottom,
        ) {
            months.forEachIndexed { index, bar ->
                val growth by rememberEntrance(index, BAR_STEP_MILLIS)
                val isSelected = bar.month == selected
                val description = describe(bar)
                Box(
                    modifier =
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(role = Role.Button) { onMonth(bar.month) }
                        .semantics {
                            contentDescription = description
                            this.selected = isSelected
                        }.testTag(TestTags.IMPULSE_MONTH_PREFIX + bar.month),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val shape = RoundedCornerShape(topStart = BarCorner, topEnd = BarCorner)
                    Box(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .fillMaxHeight((bar.fraction * growth).coerceIn(0f, 1f))
                            .heightIn(min = MinBar)
                            .clip(shape)
                            .background(if (bar.current) scheme.primary else scheme.outline)
                            .then(
                                if (isSelected) {
                                    Modifier.border(BorderStroke(SelectedBorder, scheme.onSurface), shape)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
            }
        }
        val highlighted = selected ?: months.lastOrNull { it.current }?.month
        MonthAxis(
            months = months.map { it.month },
            modifier = Modifier.padding(top = AxisTop),
            selected = selected,
            color = { month -> if (month == highlighted) scheme.onSurface else Color.Unspecified },
        )
    }
}

@Composable
internal fun WeekdayRows(weekdays: List<WeekdayUi>, label: @Composable (DayOfWeek) -> String) {
    val color = MaterialTheme.colorScheme.primary
    val style = MaterialTheme.typography.bodySmall
    val names = weekdays.map { label(it.day) }
    val values = weekdays.map { weekdayValue(it) }
    val labelWidth = rememberLabelWidth(names, style)
    val valueWidth = rememberLabelWidth(values, style)
    val gap = MaterialTheme.padding.small
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val stacked = labelWidth + valueWidth + gap * 2 > maxWidth * STACK_SHARE
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            weekdays.forEachIndexed { index, day ->
                val valueTag = TestTags.IMPULSE_WEEKDAY_VALUE_PREFIX + day.day.name
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(gap),
                    ) {
                        Text(
                            text = names[index],
                            modifier = Modifier.width(labelWidth),
                            style = style,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FillTrack(
                            day.fraction,
                            color,
                            index,
                            Modifier.weight(1f).testTag(TestTags.IMPULSE_WEEKDAY_TRACK_PREFIX + day.day.name),
                        )
                        if (!stacked) ValueText(values[index], Modifier.width(valueWidth).testTag(valueTag))
                    }
                    if (stacked) ValueText(values[index], Modifier.fillMaxWidth().testTag(valueTag))
                }
            }
        }
    }
}

@Composable
internal fun ValueText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        textAlign = TextAlign.End,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun HeatGrid(
    heat: List<HeatCellUi>,
    selected: HeatCellUi?,
    dayLabel: @Composable (DayOfWeek) -> String,
    partLabel: @Composable (ImpulseDayPart) -> String,
    partShortLabel: @Composable (ImpulseDayPart) -> String,
    onCell: (DayOfWeek, ImpulseDayPart) -> Unit,
) {
    val parts = ImpulseDayPart.entries
    val rows = heat.groupBy { it.day }.entries.toList()
    val names = rows.map { dayLabel(it.key) }
    val headers = parts.map { partLabel(it) }
    val shortHeaders = parts.map { partShortLabel(it) }
    val labelWidth = rememberLabelWidth(names, MaterialTheme.typography.bodySmall)
    val scheme = MaterialTheme.colorScheme
    val shades =
        remember(scheme.primary, scheme.surfaceContainerHighest, scheme.onSurface, scheme.inverseOnSurface) {
            heatShades(
                scheme.primary,
                scheme.surfaceContainerHighest,
                listOf(scheme.onSurface, scheme.inverseOnSurface),
                ImpulseConstants.HEAT_STEPS,
            )
        }
    Column(verticalArrangement = Arrangement.spacedBy(CellGap)) {
        HeatHeader(headers, shortHeaders, labelWidth)
        rows.forEachIndexed { row, (_, cells) ->
            Row(
                horizontalArrangement = Arrangement.spacedBy(CellGap),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = names[row],
                    modifier = Modifier.width(labelWidth),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                cells.forEachIndexed { column, cell ->
                    HeatCell(
                        cell = cell,
                        shade = shades.getOrNull(cell.level - 1),
                        index = row * parts.size + column,
                        selected = selected?.day == cell.day && selected.part == cell.part,
                        description = cellDescription(cell),
                        onClick = { onCell(cell.day, cell.part) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun HeatHeader(headers: List<String>, shortHeaders: List<String>, labelWidth: Dp) {
    val base = MaterialTheme.typography.labelSmall
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val columns = headers.size.coerceAtLeast(1)
        val cell = with(density) { ((maxWidth - labelWidth - CellGap * columns) / columns).toPx() }
        val widthOf: (String) -> Float = { measurer.measure(it, base).size.width.toFloat() }
        val fit = fitHeaders(headers, shortHeaders, cell * FIT_MARGIN, widthOf)
        val scale = fit.scale
        val style = base.copy(fontSize = base.fontSize * scale, letterSpacing = base.letterSpacing * scale)
        Row(horizontalArrangement = Arrangement.spacedBy(CellGap)) {
            Box(modifier = Modifier.width(labelWidth))
            fit.labels.forEach { header ->
                Text(
                    text = header,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    softWrap = false,
                    style = style,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
internal fun rememberLabelWidth(texts: List<String>, style: TextStyle): Dp {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    return remember(texts, style, density) {
        val widest = texts.maxOfOrNull { measurer.measure(it, style).size.width } ?: 0
        with(density) { widest.toDp() }
    }
}

@Composable
private fun HeatCell(
    cell: HeatCellUi,
    shade: HeatShade?,
    index: Int,
    selected: Boolean,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val entrance by rememberEntrance(index, CELL_STEP_MILLIS)
    val shape = RoundedCornerShape(CellCorner)
    val fill = shade?.fill ?: scheme.surfaceContainerHighest
    val text = shade?.text ?: scheme.onSurface
    Box(
        modifier =
        modifier
            .height(CellHeight)
            .alpha(entrance)
            .clip(shape)
            .background(fill)
            .then(if (selected) Modifier.border(BorderStroke(SelectedBorder, scheme.onSurface), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics {
                contentDescription = description
                this.selected = selected
            }.testTag(TestTags.IMPULSE_CELL_PREFIX + cell.day.name + "_" + cell.part.name),
        contentAlignment = Alignment.Center,
    ) {
        if (cell.count > 0) {
            Text(
                text = cell.count.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = text,
            )
        }
    }
}
