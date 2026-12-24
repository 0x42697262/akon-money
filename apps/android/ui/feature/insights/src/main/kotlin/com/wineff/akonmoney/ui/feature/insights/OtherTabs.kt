package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.theme.DISABLED_ALPHA
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.compare.CompareSummary
import com.wineff.akonmoney.ui.feature.insights.compare.compareSummaryText
import com.wineff.akonmoney.ui.feature.insights.impulse.ImpulseSummary
import com.wineff.akonmoney.ui.feature.insights.impulse.impulseSummaryText
import com.wineff.akonmoney.ui.feature.insights.inflation.InflationSummary
import com.wineff.akonmoney.ui.feature.insights.inflation.inflationSummaryText
import com.wineff.akonmoney.ui.feature.insights.momentum.MomentumSummary
import com.wineff.akonmoney.ui.feature.insights.momentum.momentumSummaryText
import com.wineff.akonmoney.ui.feature.insights.projection.ProjectionSummary
import com.wineff.akonmoney.ui.feature.insights.projection.projectionSummaryText
import com.wineff.akonmoney.ui.feature.insights.unusual.UnusualSummary
import com.wineff.akonmoney.ui.feature.insights.unusual.unusualSummaryText
import com.wineff.akonmoney.ui.core.R as CoreR

private val RowPadding = 8.dp
private const val KEY_GROUP_HEADER = "group_header"
private const val KEY_MONTHLY = "monthly"
private const val KEY_DAILY = "daily"
private const val KEY_WEEKDAYS = "weekdays"
private const val KEY_TOP_DAYS = "top_days"
private const val KEY_TOP_TXNS = "top_txns"
private const val KEY_TIERS = "tiers"
private const val KEY_STREAKS = "streaks"
private const val KEY_REPORTS_HEADER = "reports_header"

internal fun LazyListScope.categoriesTab(rows: List<GroupRowUi>, groupBy: GroupBy, actions: InsightsActions) {
    item(key = KEY_GROUP_HEADER) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
            horizontalArrangement = Arrangement.End,
        ) { GroupToggle(groupBy, actions.onGroupBy) }
    }
    items(rows, key = { "group_" + it.key }) { row -> GroupRow(row, actions.onOpen) }
}

@Composable
private fun GroupRow(row: GroupRowUi, onOpen: (InsightTarget) -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(row.target) }
            .padding(horizontal = MaterialTheme.padding.medium, vertical = RowPadding)
            .testTag(TestTags.INSIGHTS_ROW_PREFIX + row.key),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = row.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AmountText(text = row.total)
        }
        FillBar(row.fraction, tagColor(row.color), Modifier.fillMaxWidth())
        Row(verticalAlignment = Alignment.CenterVertically) {
            HintText(
                text =
                stringResource(
                    R.string.insights_categories_line,
                    row.share,
                    pluralStringResource(R.plurals.insights_count, row.count.toInt(), row.count.toInt()),
                    row.average,
                ),
                modifier = Modifier.weight(1f),
            )
            row.presence?.let { HintText(stringResource(R.string.insights_presence, it)) }
            if (row.growth is ChangeLabel.Percent) {
                ChangeText(row.growth, Modifier.padding(start = MaterialTheme.padding.small))
            }
        }
    }
}

internal fun LazyListScope.trendsTab(trends: TrendsUi, state: InsightsState, actions: InsightsActions) {
    item(key = KEY_MONTHLY) {
        InsightCard(title = stringResource(R.string.insights_monthly_totals)) {
            MonthBars(trends.months, state.monthSelection, actions.onSelectMonths)
            if (trends.monthChange is ChangeLabel.Percent) {
                Text(
                    text = stringResource(R.string.insights_month_change, trends.monthChange.text),
                    style = MaterialTheme.typography.bodySmall,
                    color = changeColor(trends.monthChange.trend),
                )
            }
        }
    }
    item(key = KEY_DAILY) {
        InsightCard(title = stringResource(R.string.insights_daily)) {
            LineChart(trends.daily, state.selectedDay, actions.onSelectDay)
        }
    }
}

internal fun LazyListScope.daysTab(days: DaysUi, state: InsightsState, actions: InsightsActions) {
    item(key = KEY_WEEKDAYS) {
        InsightCard(title = stringResource(R.string.insights_by_weekday)) {
            WeekdayBars(days.weekdays, state.weekdaySelection, actions.onSelectWeekdays)
        }
    }
    item(key = KEY_TOP_DAYS) {
        InsightCard(title = stringResource(R.string.insights_top_days)) {
            days.topDays.forEach { row ->
                val date = dateOrNull(row.title)
                ListRow(
                    row = row,
                    title = date?.let { shortDate(it) } ?: row.title,
                    subtitle =
                    pluralStringResource(
                        R.plurals.insights_count,
                        row.subtitle.toIntOrNull() ?: 0,
                        row.subtitle.toIntOrNull() ?: 0,
                    ),
                    onOpen = actions.onOpen,
                )
            }
        }
    }
    item(key = KEY_TOP_TXNS) {
        InsightCard(title = stringResource(R.string.insights_top_transactions)) {
            days.topTransactions.forEach { row ->
                ListRow(
                    row = row,
                    title = row.title,
                    subtitle = dateOrNull(row.subtitle)?.let { shortDate(it) } ?: row.subtitle,
                    onOpen = actions.onOpen,
                )
            }
        }
    }
    item(key = KEY_TIERS) {
        InsightCard(title = stringResource(R.string.insights_tiers)) {
            days.tiers.forEach { row -> BarRowItem(row, actions.onOpen) }
        }
    }
    if (days.longestStreak != null || days.longestGap != null) {
        item(key = KEY_STREAKS) {
            InsightCard(title = stringResource(R.string.insights_streaks)) {
                days.longestStreak?.let { SpanRow(it, R.plurals.insights_streak, actions.onOpen) }
                days.longestGap?.let { SpanRow(it, R.plurals.insights_gap, actions.onOpen) }
            }
        }
    }
}

@Composable
private fun ListRow(row: ListRowUi, title: String, subtitle: String, onOpen: (InsightTarget) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onOpen(row.target) }
            .padding(vertical = RowPadding)
            .testTag(TestTags.INSIGHTS_ROW_PREFIX + row.key),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            HintText(subtitle)
        }
        AmountText(text = row.amount)
    }
}

@Composable
private fun SpanRow(span: SpanUi, label: Int, onOpen: (InsightTarget) -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth().clickable { onOpen(span.target) }.padding(vertical = RowPadding),
    ) {
        Text(
            text = pluralStringResource(label, span.days.toInt(), span.days.toInt()),
            style = MaterialTheme.typography.bodyMedium,
        )
        HintText(stringResource(R.string.insights_period_span, shortDate(span.from), shortDate(span.to)))
    }
}

internal fun LazyListScope.reportsTab(
    reports: List<ReportKind>,
    inflation: InflationSummary,
    projection: ProjectionSummary,
    compare: CompareSummary,
    unusual: UnusualSummary,
    momentum: MomentumSummary,
    impulse: ImpulseSummary,
    onOpenReport: (ReportKind) -> Unit,
    onRetryReport: (ReportKind) -> Unit,
) {
    item(key = KEY_REPORTS_HEADER) { PreferenceGroupHeader(stringResource(R.string.insights_tab_reports)) }
    items(reports, key = { it.name }) { report ->
        val retry = { onRetryReport(report) }
        when (report) {
            ReportKind.LifestyleInflation -> LiveReportRow(report, inflationSummaryText(inflation), onOpenReport)

            ReportKind.Projection ->
                LiveReportRow(
                    report,
                    projectionSummaryText(projection),
                    onOpenReport,
                    retry.takeIf { projection is ProjectionSummary.Failed },
                )

            ReportKind.CompareTags ->
                LiveReportRow(
                    report,
                    compareSummaryText(compare),
                    onOpenReport,
                    retry.takeIf { compare is CompareSummary.Failed },
                )

            ReportKind.Unusual ->
                LiveReportRow(
                    report,
                    unusualSummaryText(unusual),
                    onOpenReport,
                    retry.takeIf { unusual is UnusualSummary.Failed },
                )

            ReportKind.Momentum ->
                LiveReportRow(
                    report,
                    momentumSummaryText(momentum),
                    onOpenReport,
                    retry.takeIf { momentum is MomentumSummary.Failed },
                )

            ReportKind.Impulse ->
                LiveReportRow(
                    report,
                    impulseSummaryText(impulse),
                    onOpenReport,
                    retry.takeIf { impulse is ImpulseSummary.Failed },
                )

            else -> ReportRow(report)
        }
    }
}

@Composable
private fun LiveReportRow(
    report: ReportKind,
    subtitle: String,
    onOpenReport: (ReportKind) -> Unit,
    onRetry: (() -> Unit)? = null,
) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { onOpenReport(report) }
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium)
            .testTag(TestTags.INSIGHTS_REPORT_PREFIX + report.name.lowercase()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(report.icon(), contentDescription = null, tint = MaterialTheme.colorScheme.primary)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(report.title()), style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = subtitleColor(onRetry != null),
            )
        }
        if (onRetry == null) {
            Icon(AkonIcons.ChevronRight, contentDescription = null)
        } else {
            TextButton(
                onClick = onRetry,
                modifier = Modifier.testTag(TestTags.INSIGHTS_REPORT_RETRY_PREFIX + report.name.lowercase()),
            ) {
                Text(stringResource(CoreR.string.action_retry))
            }
        }
    }
}

@Composable
private fun subtitleColor(failed: Boolean): Color =
    if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
private fun ReportRow(report: ReportKind) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium)
            .testTag(TestTags.INSIGHTS_REPORT_PREFIX + report.name.lowercase()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(
            report.icon(),
            contentDescription = null,
            modifier = Modifier.alpha(DISABLED_ALPHA),
        )
        Text(
            text = stringResource(report.title()),
            modifier = Modifier.weight(1f).alpha(DISABLED_ALPHA),
            style = MaterialTheme.typography.bodyLarge,
        )
        Pill(text = stringResource(R.string.insights_coming_soon), style = MaterialTheme.typography.labelSmall)
    }
}

private fun ReportKind.icon(): ImageVector = when (this) {
    ReportKind.Projection -> InsightIcons.QueryStats
    ReportKind.CompareTags -> InsightIcons.CompareArrows
    ReportKind.Unusual -> InsightIcons.ShowChart
    ReportKind.Impulse -> InsightIcons.Bolt
    ReportKind.Scenarios -> InsightIcons.Tune
    ReportKind.Momentum -> InsightIcons.Speed
    ReportKind.LifestyleInflation -> InsightIcons.TrendingUp
}

private fun ReportKind.title(): Int = when (this) {
    ReportKind.Projection -> R.string.insights_report_projection
    ReportKind.CompareTags -> R.string.insights_report_compare
    ReportKind.Unusual -> R.string.insights_report_unusual
    ReportKind.Impulse -> R.string.insights_report_impulse
    ReportKind.Scenarios -> R.string.insights_report_scenarios
    ReportKind.Momentum -> R.string.insights_report_momentum
    ReportKind.LifestyleInflation -> R.string.insights_report_inflation
}
