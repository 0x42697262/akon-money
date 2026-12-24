package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.NameAmountRow
import com.wineff.akonmoney.ui.feature.insights.PeriodChip
import com.wineff.akonmoney.ui.feature.insights.PeriodRangeDialog
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.periodLabel

private const val TONE_ALPHA = 0.18f
private val ListBottom = 16.dp
private val AvatarSize = 36.dp
private val AvatarGlyphSize = 20.dp
private val RowGap = 12.dp
private val StatGap = 16.dp
private val PillHorizontal = 8.dp
private val PillVertical = 2.dp
private const val KEY_PERIOD = "period"
private const val KEY_HEADLINE = "headline"
private const val KEY_TOP = "top"
private const val KEY_MONTHS = "months"
private const val KEY_WEEKDAYS = "weekdays"
private const val KEY_HEAT = "heat"

@Composable
fun ImpulseContent(state: ImpulseState, actions: ImpulseActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.impulse_title),
                navigateUp = actions.onBack,
                actions = {
                    IconButton(
                        onClick = actions.onAdjust,
                        enabled = state.load == LoadState.Content,
                        modifier = Modifier.testTag(TestTags.IMPULSE_SETTINGS),
                    ) {
                        Icon(AkonIcons.Settings, contentDescription = stringResource(R.string.impulse_adjust_title))
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        when {
            state.load == LoadState.Loading -> LoadingScreen(Modifier.padding(padding))

            state.load == LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))

            state.empty != null -> EmptyState(state, state.empty, actions, Modifier.padding(padding))

            else ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag(TestTags.IMPULSE_LIST),
                    contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
                ) { report(state, actions) }
        }
    }
    ImpulseDialogs(state, actions)
}

@Composable
private fun Period(state: ImpulseState, actions: ImpulseActions) {
    PeriodChip(
        label = periodLabel(state.period, state.from, state.to),
        range = state.period.range,
        onRange = actions.onRange,
        chipTestTag = TestTags.IMPULSE_PERIOD,
        rangeTestTagPrefix = TestTags.IMPULSE_RANGE_PREFIX,
    )
}

@Composable
private fun EmptyState(state: ImpulseState, empty: ImpulseEmpty, actions: ImpulseActions, modifier: Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        Period(state, actions)
        val history = empty == ImpulseEmpty.NoHistory
        EmptyScreen(
            title =
            stringResource(if (history) R.string.impulse_empty_history_title else R.string.impulse_empty_period_title),
            modifier = Modifier.weight(1f).testTag(TestTags.IMPULSE_EMPTY),
            message =
            stringResource(if (history) R.string.impulse_empty_history_body else R.string.impulse_empty_period_body),
            icon = InsightIcons.Bolt,
        )
    }
}

private fun LazyListScope.report(state: ImpulseState, actions: ImpulseActions) {
    item(key = KEY_PERIOD) { Period(state, actions) }
    state.headline?.let { headline ->
        item(key = KEY_HEADLINE) { HeadlineCard(headline, actions.onAdjust) }
        item(key = KEY_TOP) { TopTagsCard(headline, state) }
    }
    item(key = KEY_MONTHS) { MonthsCard(state, actions) }
    item(key = KEY_WEEKDAYS) { WeekdaysCard(state) }
    item(key = KEY_HEAT) { HeatCard(state, actions) }
}

@Composable
private fun HeadlineCard(headline: HeadlineUi, onAdjust: () -> Unit) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.IMPULSE_HEADLINE),
        title =
        if (headline.soFar) {
            stringResource(R.string.impulse_headline_so_far, monthName(headline.month))
        } else {
            monthName(headline.month)
        },
        trailing = { TrendPill(headline) },
    ) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            itemVerticalAlignment = Alignment.Bottom,
        ) {
            Text(text = headline.rate, style = MaterialTheme.typography.displaySmall)
            HintText(stringResource(R.string.impulse_headline_caption))
        }
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(StatGap),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        ) {
            Stat(headline.total, stringResource(R.string.impulse_stat_total), money = true)
            Stat(
                headline.count.toString(),
                pluralStringResource(R.plurals.impulse_stat_of, headline.purchases, headline.purchases),
            )
            Stat(headline.average, stringResource(R.string.impulse_stat_average), money = true)
        }
        HintText(versusText(headline))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(
                modifier = Modifier.weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.impulse_line, headline.threshold),
                    style = MaterialTheme.typography.bodyMedium,
                )
                HintText(howText(headline))
            }
            TextButton(onClick = onAdjust, modifier = Modifier.testTag(TestTags.IMPULSE_ADJUST_LINK)) {
                Text(text = stringResource(R.string.impulse_adjust))
            }
        }
    }
}

@Composable
private fun Stat(value: String, label: String, money: Boolean = false) {
    Column {
        if (money) {
            AmountText(text = value, style = MaterialTheme.typography.titleMedium)
        } else {
            Text(text = value, style = MaterialTheme.typography.titleMedium)
        }
        HintText(label)
    }
}

@Composable
private fun TrendPill(headline: HeadlineUi) {
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val tone =
        when (headline.trend) {
            ImpulseTrend.Up -> MaterialTheme.akonColors.warn
            ImpulseTrend.Down -> MaterialTheme.akonColors.good
            else -> neutral
        }
    Surface(
        modifier = Modifier.testTag(TestTags.IMPULSE_TREND),
        shape = MaterialTheme.shapes.extraLarge,
        color =
        if (tone == neutral) MaterialTheme.colorScheme.surfaceContainerHighest else tone.copy(alpha = TONE_ALPHA),
        contentColor = tone,
    ) {
        Text(
            text = trendPillText(headline),
            modifier = Modifier.padding(horizontal = PillHorizontal, vertical = PillVertical),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

@Composable
private fun TopTagsCard(headline: HeadlineUi, state: ImpulseState) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.IMPULSE_TOP),
        title = stringResource(R.string.impulse_top_title, monthName(headline.month)),
    ) {
        if (state.topTags.isEmpty()) {
            HintText(stringResource(R.string.impulse_top_none, monthName(headline.month)))
        }
        val counts = state.topTags.map { stringResource(R.string.impulse_top_count, it.count) }
        val countWidth = rememberLabelWidth(counts, MaterialTheme.typography.bodySmall)
        state.topTags.forEachIndexed { index, top -> TopTagRow(top, index, counts[index], countWidth) }
        if (state.moreTags > 0) HintText(stringResource(R.string.impulse_top_more, state.moreTags))
    }
}

@Composable
private fun TopTagRow(top: TopTagUi, index: Int, count: String, countWidth: Dp) {
    val color = top.tag.color()
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(RowGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TagAvatar(
            color = color,
            icon = top.tag.glyph(),
            size = AvatarSize,
            iconSize = AvatarGlyphSize,
            tint = pillTextColor(color).color(),
        )
        Column(modifier = Modifier.weight(1f)) {
            NameAmountRow(
                name = {
                    Text(
                        text = top.tag.name,
                        modifier = Modifier.padding(end = MaterialTheme.padding.small),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                },
                amount = { AmountText(text = top.total) },
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                FillTrack(
                    top.fraction,
                    color,
                    index,
                    Modifier.weight(1f).testTag(TestTags.IMPULSE_TOP_TRACK_PREFIX + top.tag.id),
                )
                ValueText(count, Modifier.width(countWidth))
            }
        }
    }
}

@Composable
private fun MonthsCard(state: ImpulseState, actions: ImpulseActions) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.IMPULSE_MONTHS),
        title = stringResource(R.string.impulse_months_title),
        trailing =
        if (state.monthsCapped) {
            { HintText(stringResource(R.string.impulse_months_capped, state.months.size)) }
        } else {
            null
        },
    ) {
        MonthBars(
            months = state.months,
            selected = state.selectedMonth?.month,
            describe = { monthInfo(it) },
            onMonth = actions.onMonth,
        )
        HintText(
            state.selectedMonth?.let { monthInfo(it) } ?: stringResource(R.string.impulse_months_hint),
            Modifier.testTag(TestTags.IMPULSE_MONTH_INFO),
        )
    }
}

@Composable
private fun WeekdaysCard(state: ImpulseState) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.IMPULSE_WEEKDAYS),
        title = stringResource(R.string.impulse_weekdays_title),
    ) {
        HintText(stringResource(R.string.impulse_weekdays_hint, periodPhrase(state.period.range)))
        WeekdayRows(state.weekdays) { dayShort(it) }
    }
}

@Composable
private fun HeatCard(state: ImpulseState, actions: ImpulseActions) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.IMPULSE_HEAT),
        title = stringResource(R.string.impulse_heat_title),
    ) {
        HintText(dayPartsLine(state.dayParts))
        HeatGrid(
            heat = state.heat,
            selected = state.selectedCell,
            dayLabel = { dayShort(it) },
            partLabel = { partName(it) },
            partShortLabel = { partShortName(it) },
            onCell = actions.onCell,
        )
        val cell = state.selectedCell
        Text(
            text = cell?.let { cellInfo(it) } ?: stringResource(R.string.impulse_heat_hint),
            modifier = Modifier.testTag(TestTags.IMPULSE_HEAT_INFO),
            style = MaterialTheme.typography.bodySmall,
            color = if (cell !=
                null
            ) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
        )
        if (state.untimed > 0) {
            HintText(
                pluralStringResource(R.plurals.impulse_heat_untimed, state.untimed, state.untimed),
                Modifier.testTag(TestTags.IMPULSE_UNTIMED),
            )
        }
    }
}

@Composable
private fun ImpulseDialogs(state: ImpulseState, actions: ImpulseActions) {
    when (state.dialog) {
        ImpulseDialog.CustomRange -> PeriodRangeDialog(state.from, state.to, actions.onCustomRange, actions.onDismiss)
        ImpulseDialog.Adjust -> state.adjust?.let { AdjustSheet(it, actions) }
        ImpulseDialog.Picker -> PickerSheet(state, actions)
        null -> Unit
    }
}
