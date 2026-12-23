package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.PageTabs
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.chart.HeatGrid
import com.wineff.akonmoney.ui.core.components.chart.HeatGridChart
import com.wineff.akonmoney.ui.core.components.chart.HeatRow
import com.wineff.akonmoney.ui.core.components.chart.Lane
import com.wineff.akonmoney.ui.core.components.chart.LaneChart
import com.wineff.akonmoney.ui.core.components.chart.LaneSpan
import com.wineff.akonmoney.ui.core.components.chart.LineSeries
import com.wineff.akonmoney.ui.core.components.chart.MultiLine
import com.wineff.akonmoney.ui.core.components.chart.MultiLineChart
import com.wineff.akonmoney.ui.core.components.chart.monthAxisLabel
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.PeriodChip
import com.wineff.akonmoney.ui.feature.insights.PeriodRangeDialog
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.periodLabel
import java.time.Month
import java.time.YearMonth

private val ListBottom = 16.dp
private const val KEY_TABS = "tabs"
private const val KEY_PERIOD = "period"
private const val KEY_EMPTY = "empty"
private const val KEY_FEED = "feed"
private const val KEY_RATE = "rate"
private const val KEY_HEATMAP = "heatmap"
private const val KEY_SPIKES = "spikes"
private const val KEY_RETURNS = "returns"

@Composable
fun UnusualContent(state: UnusualState, actions: UnusualActions) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.unusual_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (state.load == LoadState.Loading) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        if (state.load == LoadState.Error) {
            ErrorScreen(actions.onRetry, Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.UNUSUAL_LIST),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
        ) {
            item(key = KEY_TABS) { Tabs(state.tab, actions.onTab) }
            item(key = KEY_PERIOD) {
                PeriodChip(
                    label = periodLabel(state.period, state.from, state.to),
                    range = state.period.range,
                    onRange = actions.onRange,
                    chipTestTag = TestTags.UNUSUAL_PERIOD,
                    rangeTestTagPrefix = TestTags.UNUSUAL_RANGE_PREFIX,
                )
            }
            when {
                state.empty -> item(key = KEY_EMPTY) { EmptyCard() }
                state.tab == UnusualTab.Expenses -> expensesTab(state, actions)
                else -> spikesTab(state, actions)
            }
        }
    }
    if (state.dialog == UnusualDialog.CustomRange) {
        PeriodRangeDialog(state.from, state.to, actions.onCustomRange, actions.onDismiss)
    }
}

@Composable
private fun Tabs(tab: UnusualTab, onTab: (UnusualTab) -> Unit) {
    PageTabs(
        titles = UnusualTab.entries.map { stringResource(it.title()) },
        selectedIndex = tab.ordinal,
        onSelect = { onTab(UnusualTab.entries[it]) },
        modifier =
        Modifier
            .padding(vertical = MaterialTheme.padding.small)
            .testTag(TestTags.UNUSUAL_TAB_PREFIX + tab.name),
    )
}

private fun UnusualTab.title(): Int = when (this) {
    UnusualTab.Expenses -> R.string.unusual_tab_expenses
    UnusualTab.Spikes -> R.string.unusual_tab_spikes
}

private fun LazyListScope.expensesTab(state: UnusualState, actions: UnusualActions) {
    item(key = KEY_FEED) {
        FeedCard(
            title = stringResource(R.string.unusual_feed_title),
            total = state.flagged,
            rows = state.expenses,
            cardTestTag = TestTags.UNUSUAL_FEED,
            empty = stringResource(R.string.unusual_feed_empty),
            hints = listOf(stringResource(R.string.unusual_feed_hint)),
        ) { UnusualRow(it, state.to, actions.onOpenDay) }
    }
    state.rates?.let { rates -> item(key = KEY_RATE) { RateCard(rates, state.ratePoint, actions.onRatePoint) } }
    item(key = KEY_HEATMAP) { HeatmapCard(state.heatmap) }
}

private fun LazyListScope.spikesTab(state: UnusualState, actions: UnusualActions) {
    item(key = KEY_SPIKES) {
        val hint = stringResource(R.string.unusual_spikes_hint)
        val rare = stringResource(R.string.unusual_rare_hint)
        val hints = if (state.spikes.any { it.rare }) listOf(hint, rare) else listOf(hint)
        FeedCard(
            title = stringResource(R.string.unusual_spikes_title),
            total = state.spikeCount,
            rows = state.spikes,
            cardTestTag = TestTags.UNUSUAL_SPIKES,
            empty = stringResource(R.string.unusual_spikes_empty),
            hints = hints,
        ) { SpikeRow(it, state.to, actions.onOpenDay) }
    }
    item(key = KEY_RETURNS) { ReturnsCard(state.returns) }
}

@Composable
private fun RateCard(rates: RateChartUi, point: Int?, onPoint: (Int?) -> Unit) {
    val locale = currentLocale()
    val line =
        MultiLine(
            axisLabels = rates.months.map { monthAxisLabel(it, locale) },
            titles = rates.months.map { unusualMonth(it) },
            series =
            listOf(
                LineSeries(
                    stringResource(R.string.unusual_rate_legend),
                    MaterialTheme.colorScheme.error,
                    rates.rates,
                    rates.rateTexts,
                ),
                LineSeries(
                    stringResource(R.string.unusual_rate_baseline, rates.baselineText),
                    MaterialTheme.colorScheme.outline,
                    rates.months.map { rates.baseline },
                    rates.months.map { rates.baselineText },
                ),
            ),
        )
    InsightCard(title = stringResource(R.string.unusual_rate_title)) {
        MultiLineChart(
            line = line,
            description =
            stringResource(R.string.unusual_rate_description, rates.months.size, rates.latest, rates.baselineText),
            chartTestTag = TestTags.UNUSUAL_RATE,
            selected = point,
            onSelect = onPoint,
        )
        HintText(stringResource(R.string.unusual_rate_hint))
    }
}

@Composable
private fun HeatmapCard(heatmap: HeatmapUi?) {
    InsightCard(title = stringResource(R.string.unusual_heatmap_title)) {
        if (heatmap == null) {
            Text(text = stringResource(R.string.unusual_heatmap_empty), style = MaterialTheme.typography.bodyMedium)
            return@InsightCard
        }
        val locale = currentLocale()
        val busiest = heatmap.rows.maxByOrNull { row -> row.counts.sumOf { count -> count } }?.tag?.name.orEmpty()
        HeatGridChart(
            grid =
            HeatGrid(
                columns = heatmap.months.map { monthAxisLabel(it, locale) },
                groups = yearMarks(heatmap.months),
                rows = heatmap.rows.map { HeatRow(it.tag.name, it.tag.color(), it.counts) },
            ),
            description =
            stringResource(R.string.unusual_heatmap_description, heatmap.rows.size, heatmap.months.size, busiest),
            chartTestTag = TestTags.UNUSUAL_HEATMAP,
        )
    }
}

private fun yearMarks(months: List<YearMonth>): List<String?> = months.mapIndexed { index, month ->
    if (index == months.lastIndex || month.month == Month.DECEMBER) month.year.toString() else null
}

@Composable
private fun ReturnsCard(returns: ReturnsUi?) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.UNUSUAL_RETURNS),
        title = stringResource(R.string.unusual_returns_title),
    ) {
        val lanes = returns?.lanes.orEmpty()
        if (returns == null || lanes.isEmpty()) {
            Text(text = stringResource(R.string.unusual_returns_empty), style = MaterialTheme.typography.bodyMedium)
            return@InsightCard
        }
        HintText(stringResource(R.string.unusual_returns_hint))
        val latest = lanes.filter { it.lastReturn != null }.maxByOrNull { checkNotNull(it.lastReturn) }
        LaneChart(
            lanes = lanes.map { lane ->
                Lane(lane.tag.name, lane.tag.color(), lane.spans.map { LaneSpan(it.start, it.end) }, lane.marks)
            },
            startLabel = unusualDate(returns.first, returns.last),
            endLabel = unusualDate(returns.last, returns.last),
            description =
            pluralStringResource(
                R.plurals.unusual_returns_description,
                lanes.size,
                lanes.size,
                latest?.tag?.name.orEmpty(),
                latest?.lastReturn?.let { unusualDate(it, returns.last) }.orEmpty(),
            ),
            chartTestTag = TestTags.UNUSUAL_RETURNS_CHART,
        )
    }
}

@Composable
private fun EmptyCard() {
    InsightCard(modifier = Modifier.testTag(TestTags.UNUSUAL_EMPTY)) {
        Text(text = stringResource(R.string.unusual_empty), style = MaterialTheme.typography.bodyMedium)
    }
}
