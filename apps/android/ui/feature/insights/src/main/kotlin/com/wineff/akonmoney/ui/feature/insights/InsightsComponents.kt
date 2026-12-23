package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.chart.BarTone
import com.wineff.akonmoney.ui.core.components.chart.ChartCallout
import com.wineff.akonmoney.ui.core.components.chart.ChartLabelStyle
import com.wineff.akonmoney.ui.core.components.chart.ChartSelection
import com.wineff.akonmoney.ui.core.components.chart.SelectableBar
import com.wineff.akonmoney.ui.core.components.chart.SelectableBarChart
import com.wineff.akonmoney.ui.core.components.chart.detectChartGestures
import com.wineff.akonmoney.ui.core.components.chart.monthAxisLabel
import com.wineff.akonmoney.ui.core.components.chart.weekdayAxisLabel
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import com.wineff.akonmoney.ui.core.R as CoreR

internal val CardShape = RoundedCornerShape(16.dp)
internal val CardGap = 12.dp
private val CardPadding = 16.dp
private val HeaderStackGap = 4.dp
private val RowVerticalPadding = 7.dp
private val RowGap = 10.dp
private val NameWidth = 72.dp
private val AmountWidth = 68.dp
private val ChangeWidth = 40.dp
private val BarHeight = 8.dp
private val BarShape = RoundedCornerShape(4.dp)
private val ChartHeight = 96.dp
private val ToggleWidth = 168.dp
private val ToggleHeight = 34.dp
private val LineWidth = 2.dp
private val ThinLineWidth = 1.dp
private val LegendDot = 8.dp
private val MarkerRadius = 4.dp
private const val HALF = 0.5f
private const val DIM_ALPHA = 0.45f

@Composable
internal fun InsightCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    trailing: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = CardGap / 2)
            .clip(CardShape)
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(CardPadding),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        if (trailing != null) {
            CardHeader(title.orEmpty(), trailing)
        } else if (title != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                CardTitle(title, Modifier.weight(1f))
            }
        }
        content()
    }
}

@Composable
private fun CardTitle(title: String, modifier: Modifier = Modifier) {
    Text(
        text = title,
        modifier = modifier,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CardHeader(title: String, trailing: @Composable () -> Unit) {
    Layout(content = {
        CardTitle(title)
        Box { trailing() }
    }) { measurables, constraints ->
        val (titleMeasurable, trailingMeasurable) = measurables
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = trailingMeasurable.measure(loose)
        val room = (constraints.maxWidth - end.width).coerceAtLeast(0)
        if (titleMeasurable.minIntrinsicWidth(constraints.maxHeight) <= room) {
            val start = titleMeasurable.measure(loose.copy(minWidth = room, maxWidth = room))
            val height = maxOf(start.height, end.height)
            layout(constraints.maxWidth, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(room, (height - end.height) / 2)
            }
        } else {
            val start = titleMeasurable.measure(loose)
            val gap = HeaderStackGap.roundToPx()
            layout(constraints.maxWidth, start.height + gap + end.height) {
                start.placeRelative(0, 0)
                end.placeRelative(0, start.height + gap)
            }
        }
    }
}

@Composable
internal fun NameAmountRow(
    name: @Composable () -> Unit,
    amount: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(modifier = modifier, content = {
        Box { name() }
        Box { amount() }
    }) { measurables, constraints ->
        val (nameMeasurable, amountMeasurable) = measurables
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val end = amountMeasurable.measure(loose)
        if (end.width * 2 <= constraints.maxWidth) {
            val room = constraints.maxWidth - end.width
            val start = nameMeasurable.measure(loose.copy(minWidth = room, maxWidth = room))
            val height = maxOf(start.height, end.height)
            layout(constraints.maxWidth, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(room, (height - end.height) / 2)
            }
        } else {
            val start = nameMeasurable.measure(loose)
            layout(constraints.maxWidth, start.height + end.height) {
                start.placeRelative(0, 0)
                end.placeRelative(constraints.maxWidth - end.width, start.height)
            }
        }
    }
}

@Composable
internal fun GroupToggle(groupBy: GroupBy, onGroupBy: (GroupBy) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.width(ToggleWidth).heightIn(min = ToggleHeight)) {
        GroupBy.entries.forEachIndexed { index, group ->
            SegmentedButton(
                selected = groupBy == group,
                onClick = { onGroupBy(group) },
                modifier = Modifier.testTag(TestTags.INSIGHTS_GROUP_PREFIX + group.name.lowercase()),
                shape = SegmentedButtonDefaults.itemShape(index = index, count = GroupBy.entries.size),
                icon = {},
            ) {
                Text(
                    text =
                    stringResource(
                        if (group ==
                            GroupBy.Category
                        ) {
                            R.string.insights_group_category
                        } else {
                            R.string.insights_group_tag
                        },
                    ),
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
internal fun BarRowItem(row: BarRow, onOpen: (InsightTarget) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(row.target) }
            .padding(vertical = RowVerticalPadding)
            .testTag(TestTags.INSIGHTS_ROW_PREFIX + row.key),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RowGap),
        ) {
            Text(
                text = row.label,
                modifier = Modifier.width(NameWidth),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            FillBar(row.fraction, row.color?.let(::tagColor) ?: MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        }
        AmountText(text = row.amount, modifier = Modifier.widthIn(min = AmountWidth))
        if (row.change != ChangeLabel.None) ChangeText(row.change, Modifier.width(ChangeWidth))
    }
}

@Composable
internal fun FillBar(fraction: Float, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier =
        modifier
            .height(BarHeight)
            .clip(BarShape)
            .background(MaterialTheme.colorScheme.surfaceContainerHighest),
    ) {
        Box(
            modifier =
            Modifier
                .fillMaxHeight()
                .fillMaxWidth(fraction.coerceIn(0f, 1f))
                .clip(BarShape)
                .background(color),
        )
    }
}

@Composable
internal fun changeColor(trend: Trend): Color = when (trend) {
    Trend.Up -> MaterialTheme.akonColors.warn
    Trend.Down -> MaterialTheme.akonColors.good
    Trend.Flat -> MaterialTheme.colorScheme.onSurfaceVariant
}

@Composable
internal fun ChangeText(change: ChangeLabel, modifier: Modifier = Modifier) {
    val (text, color) =
        when (change) {
            is ChangeLabel.Percent -> change.text to changeColor(change.trend)

            ChangeLabel.New -> stringResource(R.string.insights_change_new) to
                MaterialTheme.colorScheme.onSurfaceVariant

            ChangeLabel.None -> "" to MaterialTheme.colorScheme.onSurfaceVariant
        }
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        textAlign = TextAlign.End,
    )
}

@Composable
internal fun MonthBars(
    bars: List<ChartBar>,
    selection: BarSelection,
    onSelection: (BarSelection) -> Unit,
    testTagPrefix: String = TestTags.INSIGHTS_BAR_PREFIX,
) {
    val locale = currentLocale()
    val anyHighlight = bars.any { it.highlighted }
    val titleFormat = DateFormats.formatter(DateSkeleton.ShortMonthYear, locale)
    SelectableBarChart(
        bars =
        bars.map { bar ->
            val month = monthOrNull(bar.key)
            SelectableBar(
                key = bar.key,
                value = bar.value,
                axisLabel = month?.let { monthAxisLabel(it, locale) }.orEmpty(),
                title = month?.format(titleFormat) ?: bar.key,
                amount = bar.amount,
                tone = if (!anyHighlight || bar.highlighted) BarTone.Normal else BarTone.Dim,
            )
        },
        selection = selection,
        onSelection = onSelection,
        labelStyle = ChartLabelStyle.Months,
        testTagPrefix = testTagPrefix,
    )
}

@Composable
internal fun WeekdayBars(bars: List<ChartBar>, selection: BarSelection, onSelection: (BarSelection) -> Unit) {
    val locale = currentLocale()
    SelectableBarChart(
        bars =
        bars.map { bar ->
            val day = bar.key.toIntOrNull()?.let(DayOfWeek::of)
            SelectableBar(
                key = bar.key,
                value = bar.value,
                axisLabel = day?.let { weekdayAxisLabel(it, locale) }.orEmpty(),
                title = day?.getDisplayName(TextStyle.FULL, locale) ?: bar.key,
                amount = bar.amount,
            )
        },
        selection = selection,
        onSelection = onSelection,
        labelStyle = ChartLabelStyle.Weekdays,
        testTagPrefix = TestTags.INSIGHTS_BAR_PREFIX,
    )
}

@Composable
internal fun LineChart(
    points: List<DailyPointUi>,
    selected: LocalDate?,
    onSelect: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = ChartHeight,
) {
    val daily = MaterialTheme.colorScheme.primary.copy(alpha = DIM_ALPHA)
    val short = MaterialTheme.colorScheme.primary
    val long = MaterialTheme.akonColors.warn
    val marker = MaterialTheme.colorScheme.onSurface
    val currentPoints by rememberUpdatedState(points)
    val currentSelected by rememberUpdatedState(selected)
    val currentOnSelect by rememberUpdatedState(onSelect)
    val selectedIndex = points.indexOfFirst { it.date == selected }.takeIf { it >= 0 }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        ChartCallout(
            text =
            selectedIndex?.let {
                stringResource(CoreR.string.chart_callout, pointDate(points, it), points[it].amount)
            },
            center = selectedIndex?.let { if (points.size > 1) it.toFloat() / (points.size - 1) else HALF },
            onClear = { currentOnSelect(null) },
            testTag = TestTags.CHART_CALLOUT_PREFIX + TestTags.INSIGHTS_DAILY_CHART,
        )
        Canvas(
            modifier =
            Modifier
                .fillMaxWidth()
                .height(height)
                .testTag(TestTags.INSIGHTS_DAILY_CHART)
                .pointerInput(Unit) {
                    detectChartGestures(
                        indexAt = { x, width -> ChartSelection.pointAt(x, width, currentPoints.size) },
                        onTap = { index ->
                            val date = index?.let(currentPoints::getOrNull)?.date
                            currentOnSelect(if (date == currentSelected) null else date)
                        },
                        onScrub = { index ->
                            currentPoints.getOrNull(index)?.date?.takeIf { it != currentSelected }?.let(currentOnSelect)
                        },
                    )
                },
        ) {
            if (points.size < 2) return@Canvas
            val largest = points.maxOf { maxOf(it.total, it.avg7, it.avg30) }.takeIf { it > 0 } ?: 1.0
            val step = size.width / (points.size - 1)
            fun y(value: Double): Float = size.height - (value / largest).toFloat() * size.height
            fun line(value: (DailyPointUi) -> Double): Path = Path().apply {
                points.forEachIndexed { index, point ->
                    val x = index * step
                    if (index == 0) moveTo(x, y(value(point))) else lineTo(x, y(value(point)))
                }
            }
            drawPath(line { it.total }, daily, style = Stroke(ThinLineWidth.toPx()))
            drawPath(line { it.avg30 }, long, style = Stroke(LineWidth.toPx()))
            drawPath(line { it.avg7 }, short, style = Stroke(LineWidth.toPx()))
            drawLine(daily, Offset(0f, size.height), Offset(size.width, size.height))
            selectedIndex?.let { index ->
                val x = index * step
                drawLine(marker, Offset(x, 0f), Offset(x, size.height), strokeWidth = ThinLineWidth.toPx())
                drawCircle(marker, MarkerRadius.toPx(), Offset(x, y(points[index].total)))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
            Legend(daily, stringResource(R.string.insights_legend_daily))
            Legend(short, stringResource(R.string.insights_legend_avg7))
            Legend(long, stringResource(R.string.insights_legend_avg30))
        }
    }
}

@Composable
private fun pointDate(points: List<DailyPointUi>, index: Int): String {
    val crossesYears = points.first().date.year != points.last().date.year
    if (!crossesYears) return shortDate(points[index].date)
    val format = DateFormats.formatter(DateSkeleton.DayYear, currentLocale())
    return points[index].date.format(format)
}

@Composable
private fun Legend(color: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(LegendDot).background(color, CircleShape))
        Text(
            text = text,
            modifier = Modifier.padding(start = MaterialTheme.padding.extraSmall),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
