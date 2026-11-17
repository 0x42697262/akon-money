package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.theme.padding

private val HighlightPadding = 6.dp
private val StatRowGap = 12.dp
private const val KEY_STATS = "stats"
private const val KEY_HIGHLIGHTS = "highlights"
private const val KEY_COMPARISON = "comparison"
private const val KEY_MONTHS = "months"
private const val STATS_PER_ROW = 2

internal fun LazyListScope.overviewTab(overview: OverviewUi, groupBy: GroupBy, actions: InsightsActions) {
    item(key = KEY_STATS) { StatsCard(overview.stats) }
    item(key = KEY_HIGHLIGHTS) { HighlightsCard(overview.highlights, actions.onOpen) }
    item(key = KEY_COMPARISON) {
        InsightCard(
            title = stringResource(R.string.insights_vs_average),
            trailing = { GroupToggle(groupBy, actions.onGroupBy) },
        ) {
            if (overview.comparisons.isEmpty()) HintText(stringResource(R.string.insights_period_empty))
            overview.comparisons.forEach { row -> BarRowItem(row, actions.onOpen) }
        }
    }
    item(key = KEY_MONTHS) {
        InsightCard(title = stringResource(R.string.insights_last_twelve_months)) {
            BarChart(overview.lastTwelveMonths, label = { monthInitial(it) }, onOpen = actions.onOpen)
        }
    }
}

@Composable
private fun StatsCard(stats: List<StatTile>) {
    InsightCard {
        stats.chunked(STATS_PER_ROW).forEach { row ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(StatRowGap)) {
                row.forEach { stat -> StatItem(stat, Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun StatItem(stat: StatTile, modifier: Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Icon(stat.kind.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column(modifier = Modifier.padding(start = MaterialTheme.padding.small)) {
            Text(text = stat.value, style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(stat.kind.label()),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private fun StatKind.icon(): ImageVector = when (this) {
    StatKind.Spent -> InsightIcons.Payments
    StatKind.Expenses -> AkonIcons.ReceiptLong
    StatKind.PerDay -> InsightIcons.CalendarToday
    StatKind.Median -> InsightIcons.Functions
}

private fun StatKind.label(): Int = when (this) {
    StatKind.Spent -> R.string.insights_stat_spent
    StatKind.Expenses -> R.string.insights_stat_expenses
    StatKind.PerDay -> R.string.insights_stat_per_day
    StatKind.Median -> R.string.insights_stat_median
}

@Composable
private fun HighlightsCard(highlights: List<HighlightItem>, onOpen: (InsightTarget) -> Unit) {
    InsightCard(title = stringResource(R.string.insights_highlights)) {
        if (highlights.isEmpty()) HintText(stringResource(R.string.insights_highlights_none))
        highlights.forEachIndexed { index, highlight ->
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { onOpen(highlight.target) }
                    .padding(vertical = HighlightPadding)
                    .testTag(TestTags.INSIGHTS_HIGHLIGHT_PREFIX + index),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
            ) {
                Icon(highlight.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(text = highlightText(highlight), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun HighlightItem.icon(): ImageVector = when (this) {
    is HighlightItem.Above -> InsightIcons.TrendingUp
    is HighlightItem.Below -> InsightIcons.TrendingDown
    is HighlightItem.New -> AkonIcons.NewLabel
    is HighlightItem.BiggestDay -> AkonIcons.Event
}

@Composable
internal fun highlightText(highlight: HighlightItem): String = when (highlight) {
    is HighlightItem.Above -> stringResource(R.string.insights_highlight_above, highlight.name, highlight.percent)

    is HighlightItem.Below -> stringResource(R.string.insights_highlight_below, highlight.name, highlight.percent)

    is HighlightItem.New -> stringResource(R.string.insights_highlight_new, highlight.name, highlight.total)

    is HighlightItem.BiggestDay ->
        pluralStringResource(
            R.plurals.insights_highlight_biggest_day,
            highlight.count,
            shortDate(highlight.date),
            highlight.total,
            highlight.count,
        )
}
