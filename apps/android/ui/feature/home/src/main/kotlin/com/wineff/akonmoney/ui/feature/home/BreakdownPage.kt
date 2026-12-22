package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale

private val RowVerticalPadding = 10.dp
private val RowGap = 12.dp
private val NameWidth = 72.dp
private val AmountWidth = 84.dp
private val ChangeWidth = 44.dp
private val BarHeight = 10.dp
private val BarShape = RoundedCornerShape(5.dp)
private val ToggleWidth = 176.dp
private val ToggleHeight = 36.dp
private val SectionGap = 14.dp
private const val KEY_HEADER = "header"
private const val KEY_NOTE = "note"
private const val KEY_BIGGEST = "biggest"
private const val KEY_EMPTY = "empty"

@Composable
internal fun BreakdownPage(breakdown: Breakdown?, actions: HomeActions, contentPadding: PaddingValues) {
    if (breakdown == null) return
    LazyColumn(modifier = Modifier.fillMaxSize(), contentPadding = contentPadding) {
        item(key = KEY_HEADER) { BreakdownHeader(breakdown, actions.onGroupBy) }
        if (breakdown.rows.isEmpty()) {
            item(key = KEY_EMPTY) { HintText(text = stringResource(R.string.home_breakdown_empty)) }
        }
        items(breakdown.rows, key = { it.name }) { row -> BreakdownRowItem(row, actions.onOpenInsights) }
        item(key = KEY_NOTE) {
            HintText(
                text = pluralStringResource(R.plurals.home_breakdown_note, breakdown.dayOfMonth, breakdown.dayOfMonth),
                modifier = Modifier.padding(top = RowVerticalPadding),
            )
        }
        breakdown.biggest?.let { biggest ->
            item(key = KEY_BIGGEST) {
                HomeCard(
                    modifier = Modifier.padding(top = SectionGap),
                    contentPadding = PaddingValues(vertical = CardContentPadding),
                ) {
                    Column {
                        Text(
                            text = stringResource(R.string.home_biggest),
                            modifier = Modifier.padding(horizontal = CardContentPadding),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        HomeExpenseRow(
                            item = biggest,
                            showId = false,
                            trailing = DateFormats.format(biggest.date, DateSkeleton.Day, currentLocale()),
                            modifier = Modifier.padding(top = RowGap / 2),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BreakdownHeader(breakdown: Breakdown, onGroupBy: (GroupBy) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text =
            pluralStringResource(
                R.plurals.home_breakdown_summary,
                breakdown.count.toInt(),
                breakdown.total,
                breakdown.count.toInt(),
            ),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.width(ToggleWidth).heightIn(min = ToggleHeight)) {
            GroupBy.entries.forEachIndexed { index, group ->
                SegmentedButton(
                    selected = breakdown.groupBy == group,
                    onClick = { onGroupBy(group) },
                    modifier = Modifier.testTag(TestTags.HOME_GROUP_PREFIX + group.name.lowercase()),
                    shape = SegmentedButtonDefaults.itemShape(index = index, count = GroupBy.entries.size),
                    icon = {},
                ) {
                    Text(
                        text =
                        stringResource(
                            if (group == GroupBy.Category) R.string.home_group_category else R.string.home_group_tag,
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun BreakdownRowItem(row: BreakdownRow, onOpen: () -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onOpen)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RowGap),
        ) {
            Text(
                text = row.name,
                modifier = Modifier.width(NameWidth),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Box(
                modifier =
                Modifier
                    .weight(1f)
                    .height(BarHeight)
                    .clip(BarShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
            ) {
                Box(
                    modifier =
                    Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(row.fraction.coerceIn(0f, 1f))
                        .clip(BarShape)
                        .background(tagColor(row.color)),
                )
            }
        }
        AmountText(text = row.amount, modifier = Modifier.widthIn(min = AmountWidth))
        ChangeText(row.change)
    }
}

@Composable
private fun ChangeText(change: BreakdownChange) {
    val colors = MaterialTheme.akonColors
    val (text, color) =
        when (change) {
            is BreakdownChange.Percent ->
                change.text to
                    when (change.trend) {
                        Trend.Up -> colors.warn
                        Trend.Down -> colors.good
                        Trend.Flat -> MaterialTheme.colorScheme.onSurfaceVariant
                    }

            BreakdownChange.New -> stringResource(R.string.home_change_new) to
                MaterialTheme.colorScheme.onSurfaceVariant

            BreakdownChange.None -> "" to MaterialTheme.colorScheme.onSurfaceVariant
        }
    Text(
        text = text,
        modifier = Modifier.widthIn(min = ChangeWidth),
        style = MaterialTheme.typography.labelSmall,
        color = color,
        textAlign = TextAlign.End,
        maxLines = 1,
    )
}
