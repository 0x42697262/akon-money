package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.chart.BarTone
import com.wineff.akonmoney.ui.core.components.chart.ChartRange
import com.wineff.akonmoney.ui.core.components.chart.MonthLine
import com.wineff.akonmoney.ui.core.components.chart.MonthLineChart
import com.wineff.akonmoney.ui.core.components.chart.SelectableBar
import com.wineff.akonmoney.ui.core.components.chart.dayAxisLabel
import com.wineff.akonmoney.ui.core.components.row.ExpenseListRow
import com.wineff.akonmoney.ui.core.components.row.clockTime
import com.wineff.akonmoney.ui.core.components.row.weekdayTime
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.format.is24HourClock
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.YearMonth
import java.util.Locale

private val CardShape = RoundedCornerShape(16.dp)
private val CardPadding = 16.dp
private val CardSpacing = 12.dp
private val ChartTopPadding = 8.dp
private val StatsTopPadding = 10.dp
private val ClearButtonSize = 32.dp
private val ClearIconSize = 18.dp

@Composable
internal fun MonthsPage(state: HistoryState, actions: HistoryActions, contentPadding: PaddingValues) {
    if (state.months.isEmpty()) {
        HistoryEmpty(state, actions)
        return
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TestTags.HISTORY_MONTHS),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(CardSpacing),
    ) {
        items(state.months, key = { HistoryConstants.MONTH_KEY_PREFIX + it.month }) { card ->
            MonthCardView(card, actions)
        }
    }
}

internal val LocalMonthCardProbe = staticCompositionLocalOf<(YearMonth) -> Unit> { {} }

@Composable
private fun MonthCardView(card: MonthCard, actions: HistoryActions) {
    LocalMonthCardProbe.current(card.month)
    val day = card.selectedDays
    val compact = !card.isCurrent
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(bottom = CardPadding)) {
            Column(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .clickable { actions.onShowMonth(card.month) }
                    .padding(start = CardPadding, end = CardPadding, top = CardPadding)
                    .testTag(TestTags.HISTORY_MONTH_PREFIX + card.month),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = if (day != null) AnnotatedString(rangeTitle(day.range)) else monthTitle(card),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    card.change?.takeIf { day == null }?.let { change -> ChangeLabel(change, card.trend) }
                    if (day != null) {
                        IconButton(
                            onClick = { actions.onSelectRange(card.month, null) },
                            modifier = Modifier.size(
                                ClearButtonSize,
                            ).testTag(TestTags.HISTORY_RANGE_CLEAR_PREFIX + card.month),
                        ) {
                            Icon(
                                AkonIcons.Close,
                                contentDescription = stringResource(R.string.history_range_clear),
                                modifier = Modifier.size(ClearIconSize),
                            )
                        }
                    }
                }
                AmountText(
                    text = day?.total ?: card.total,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
            Column(modifier = Modifier.padding(horizontal = CardPadding)) {
                MonthChart(card, compact, actions)
                if (!compact) card.curve?.let { MonthStats(it) }
            }
            if (day != null) DayDetail(day)
        }
    }
}

@Composable
private fun ChangeLabel(change: String, trend: Trend) {
    Text(
        text = stringResource(R.string.history_vs_normal, change),
        style = MaterialTheme.typography.labelMedium,
        color =
        when (trend) {
            Trend.Up -> MaterialTheme.akonColors.warn
            Trend.Down -> MaterialTheme.akonColors.good
            Trend.Flat -> MaterialTheme.colorScheme.onSurfaceVariant
        },
    )
}

@Composable
private fun monthTitle(card: MonthCard) = buildAnnotatedString {
    val name = card.month.format(DateFormats.formatter(DateSkeleton.MonthYear, currentLocale()))
    val full =
        if (card.isCurrent) {
            stringResource(R.string.history_month_so_far, name)
        } else {
            pluralStringResource(R.plurals.history_month_count, card.count, card.count, name)
        }
    val start = full.indexOf(name)
    if (start < 0) {
        append(full)
        return@buildAnnotatedString
    }
    append(full.substring(0, start))
    withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface)) { append(name) }
    append(full.substring(start + name.length))
}

@Composable
private fun rangeTitle(range: DayRange): String {
    val locale = currentLocale()
    val start = range.start.format(DateFormats.formatter(DateSkeleton.Day, locale))
    if (range.start == range.end) return start
    val end = range.end.format(DateFormats.formatter(DateSkeleton.DayOfMonth, locale))
    return pluralStringResource(R.plurals.history_range, range.dayCount, range.dayCount, start, end)
}

@Composable
private fun MonthChart(card: MonthCard, compact: Boolean, actions: HistoryActions) {
    val titleFormat = DateFormats.formatter(DateSkeleton.WeekdayDay, currentLocale())
    val curve = card.curve
    val line =
        MonthLine(
            days =
            card.bars.map { bar ->
                SelectableBar(
                    key = bar.date.toString(),
                    value = bar.fraction.toDouble(),
                    axisLabel = dayAxisLabel(bar.date),
                    title = bar.date.format(titleFormat),
                    amount = bar.amount,
                    tone = if (bar.isHigh) BarTone.Alert else BarTone.Normal,
                    enabled = !bar.isFuture && bar.fraction > 0f,
                )
            },
            cumulative = curve?.cumulative.orEmpty(),
            median = curve?.median.orEmpty(),
            low = curve?.low.orEmpty(),
            high = curve?.high.orEmpty(),
            lastMonth = curve?.lastMonth.orEmpty(),
            projection = curve?.projection.orEmpty(),
            projectionLabel = curve?.projectedShort?.let { stringResource(R.string.history_chart_estimate, it) },
            showToday = card.isCurrent,
            lastSelectable = card.bars.indexOfLast { !it.isFuture },
        )
    MonthLineChart(
        line = line,
        range = card.range?.let { range -> chartRange(card, range) },
        onRange = { chosen -> actions.onSelectRange(card.month, chosen?.let { dayRange(card, it) }) },
        testTagPrefix = TestTags.HISTORY_DAY_BAR_PREFIX,
        description = chartDescription(card),
        chartTestTag = TestTags.HISTORY_MONTH_CHART_PREFIX + card.month,
        modifier = Modifier.padding(top = ChartTopPadding),
        compact = compact,
    )
}

private fun chartRange(card: MonthCard, range: DayRange): ChartRange? {
    val start = card.bars.indexOfFirst { it.date == range.start }
    val end = card.bars.indexOfFirst { it.date == range.end }
    return if (start < 0 || end < 0) null else ChartRange.between(start, end)
}

private fun dayRange(card: MonthCard, range: ChartRange): DayRange? {
    val start = card.bars.getOrNull(range.start)?.date
    val end = card.bars.getOrNull(range.end)?.date
    return if (start == null || end == null) null else DayRange(start, end)
}

@Composable
private fun chartDescription(card: MonthCard): String {
    val curve = card.curve ?: return monthTitle(card).text
    val locale = currentLocale()
    val spent =
        if (card.isCurrent) {
            stringResource(
                R.string.history_chart_spent_by,
                card.total,
                curve.lastDay.format(DateFormats.formatter(DateSkeleton.Day, locale)),
            )
        } else {
            stringResource(
                R.string.history_chart_spent_in,
                card.total,
                card.month.format(DateFormats.formatter(DateSkeleton.MonthYear, locale)),
            )
        }
    val versus =
        curve.changePercent?.let { percent ->
            when (card.trend) {
                Trend.Up -> stringResource(R.string.history_chart_above, percent)
                Trend.Down -> stringResource(R.string.history_chart_below, percent)
                Trend.Flat -> stringResource(R.string.history_chart_level)
            }
        }
    val projected = curve.projectedTotal?.let { stringResource(R.string.history_chart_projected, it) }
    return listOfNotNull(spent, versus, projected).joinToString(stringResource(R.string.history_chart_separator))
}

@Composable
private fun MonthStats(curve: MonthCurveUi) {
    Row(modifier = Modifier.fillMaxWidth().padding(top = StatsTopPadding)) {
        Stat(stringResource(R.string.history_stat_per_day), curve.perDay, Modifier.weight(1f))
        Stat(stringResource(R.string.history_stat_median_day), curve.medianDay, Modifier.weight(1f))
        Stat(stringResource(R.string.history_stat_biggest), curve.biggest, Modifier.weight(1f))
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    Column(modifier = modifier) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun DayDetail(day: SelectedDays) {
    val locale = currentLocale()
    val is24Hour = is24HourClock()
    val tag = TestTags.HISTORY_DAY_DETAIL_PREFIX + day.days.joinToString(DAY_TAG_SEPARATOR)
    Column(modifier = Modifier.fillMaxWidth().testTag(tag)) {
        day.items.forEach { item ->
            ExpenseListRow(
                data = item.toRow(rowTime(item, day, locale, is24Hour)),
                modifier = Modifier.fillMaxWidth().testTag(TestTags.EXPENSE_ROW_PREFIX + item.id),
            )
        }
    }
}

private const val DAY_TAG_SEPARATOR = "_"

private fun rowTime(item: HistoryItem, day: SelectedDays, locale: Locale, is24Hour: Boolean): String? =
    if (day.range.dayCount > 1) {
        weekdayTime(item.date, item.time, locale, is24Hour)
    } else {
        item.time?.let { clockTime(it, locale, is24Hour) }
    }
