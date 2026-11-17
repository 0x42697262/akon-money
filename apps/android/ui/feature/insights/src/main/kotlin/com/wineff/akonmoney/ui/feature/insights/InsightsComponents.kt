package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding

internal val CardShape = RoundedCornerShape(16.dp)
internal val CardGap = 12.dp
private val CardPadding = 16.dp
private val RowVerticalPadding = 7.dp
private val RowGap = 10.dp
private val NameWidth = 72.dp
private val AmountWidth = 68.dp
private val ChangeWidth = 40.dp
private val BarHeight = 8.dp
private val BarShape = RoundedCornerShape(4.dp)
private val ChartHeight = 96.dp
private val ChartGap = 4.dp
private val MaxColumnWidth = 40.dp
private val ColumnShape = RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp)
private val ToggleWidth = 168.dp
private val ToggleHeight = 34.dp
private val LineWidth = 2.dp
private val ThinLineWidth = 1.dp
private val LegendDot = 8.dp
private const val MIN_COLUMN_FRACTION = 0.02f
private const val DIM_ALPHA = 0.45f
private const val MUTED_ALPHA = 0.25f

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
        if (title != null || trailing != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = title.orEmpty(),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                trailing?.invoke()
            }
        }
        content()
    }
}

@Composable
internal fun GroupToggle(groupBy: GroupBy, onGroupBy: (GroupBy) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.width(ToggleWidth).height(ToggleHeight)) {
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
        Text(
            text = row.label,
            modifier = Modifier.width(NameWidth),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        FillBar(row.fraction, row.color?.let(::tagColor) ?: MaterialTheme.colorScheme.primary, Modifier.weight(1f))
        AmountText(text = row.amount, modifier = Modifier.width(AmountWidth))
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
internal fun BarChart(
    bars: List<ChartBar>,
    label: @Composable (ChartBar) -> String,
    onOpen: (InsightTarget) -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = ChartHeight,
    color: Color = MaterialTheme.colorScheme.primary,
) {
    val largest = bars.maxOfOrNull { it.value }?.takeIf { it > 0 } ?: 1.0
    val anyHighlight = bars.any { it.highlighted }
    Row(modifier = modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(ChartGap)) {
        bars.forEach { bar ->
            Column(
                modifier =
                Modifier
                    .weight(1f)
                    .clickable(enabled = bar.target != null) { bar.target?.let(onOpen) }
                    .testTag(TestTags.INSIGHTS_BAR_PREFIX + bar.key),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(modifier = Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.BottomCenter) {
                    val fraction = (bar.value / largest).toFloat().coerceAtLeast(MIN_COLUMN_FRACTION)
                    Box(
                        modifier =
                        Modifier
                            .widthIn(max = MaxColumnWidth)
                            .fillMaxWidth()
                            .fillMaxHeight(fraction)
                            .clip(ColumnShape)
                            .background(
                                when {
                                    !anyHighlight || bar.highlighted -> color
                                    else -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = MUTED_ALPHA)
                                },
                            ),
                    )
                }
                Text(
                    text = label(bar),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
internal fun LineChart(points: List<DailyPointUi>, modifier: Modifier = Modifier, height: Dp = ChartHeight) {
    val daily = MaterialTheme.colorScheme.primary.copy(alpha = DIM_ALPHA)
    val short = MaterialTheme.colorScheme.primary
    val long = MaterialTheme.akonColors.warn
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
        Canvas(modifier = Modifier.fillMaxWidth().height(height)) {
            if (points.size < 2) return@Canvas
            val largest = points.maxOf { maxOf(it.total, it.avg7, it.avg30) }.takeIf { it > 0 } ?: 1.0
            val step = size.width / (points.size - 1)
            fun line(value: (DailyPointUi) -> Double): Path = Path().apply {
                points.forEachIndexed { index, point ->
                    val x = index * step
                    val y = size.height - (value(point) / largest).toFloat() * size.height
                    if (index == 0) moveTo(x, y) else lineTo(x, y)
                }
            }
            drawPath(line { it.total }, daily, style = Stroke(ThinLineWidth.toPx()))
            drawPath(line { it.avg30 }, long, style = Stroke(LineWidth.toPx()))
            drawPath(line { it.avg7 }, short, style = Stroke(LineWidth.toPx()))
            drawLine(daily, Offset(0f, size.height), Offset(size.width, size.height))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
            Legend(daily, stringResource(R.string.insights_legend_daily))
            Legend(short, stringResource(R.string.insights_legend_avg7))
            Legend(long, stringResource(R.string.insights_legend_avg30))
        }
    }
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
