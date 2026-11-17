package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import com.wineff.akonmoney.ui.core.components.ExpenseRow
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.chart.BarTone
import com.wineff.akonmoney.ui.core.components.chart.ChartLabelStyle
import com.wineff.akonmoney.ui.core.components.chart.SelectableBar
import com.wineff.akonmoney.ui.core.components.chart.SelectableBarChart
import com.wineff.akonmoney.ui.core.components.chart.dayAxisLabel
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.tagGlyph
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val CardShape = RoundedCornerShape(16.dp)
private val CardPadding = 16.dp
private val CardSpacing = 12.dp
private val BarsHeight = 44.dp
private val BarsTopPadding = 8.dp
private const val TAG_SEPARATOR = ", "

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
            MonthCardView(card, state, actions)
        }
    }
}

@Composable
private fun MonthCardView(card: MonthCard, state: HistoryState, actions: HistoryActions) {
    val day = card.selectedDay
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
                        text = if (day != null) AnnotatedString(dayTitle(day, state)) else monthTitle(card),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    card.change?.takeIf { day == null }?.let { change -> ChangeLabel(change, card.trend) }
                }
                AmountText(
                    text = day?.total ?: card.total,
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
            Column(modifier = Modifier.padding(horizontal = CardPadding)) {
                DayBars(card, actions)
            }
            if (day != null) DayDetail(day, actions)
        }
    }
}

@Composable
private fun ChangeLabel(change: String, trend: Trend) {
    Text(
        text = change,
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
    val name = card.month.format(DateTimeFormatter.ofPattern(HistoryConstants.MONTH_TITLE_PATTERN, currentLocale()))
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
private fun dayTitle(day: SelectedDay, state: HistoryState): String =
    dayLabelText(dayLabel(day.date, state.today, currentLocale()))

@Composable
private fun DayBars(card: MonthCard, actions: HistoryActions) {
    val titleFormat = DateTimeFormatter.ofPattern(HistoryConstants.DAY_TITLE_PATTERN, currentLocale())
    SelectableBarChart(
        bars =
        card.bars.map { bar ->
            SelectableBar(
                key = bar.date.toString(),
                value = bar.fraction.toDouble(),
                axisLabel = dayAxisLabel(bar.date),
                title = bar.date.format(titleFormat),
                amount = bar.amount,
                tone = if (bar.isHigh) BarTone.Alert else BarTone.Normal,
                mutedValue = bar.mutedFraction.toDouble(),
                enabled = !bar.isFuture && bar.fraction > 0f,
            )
        },
        selectedKey = card.selectedDay?.date?.toString(),
        onSelect = { key -> actions.onSelectDay(key?.let(LocalDate::parse)) },
        labelStyle = ChartLabelStyle.Days,
        testTagPrefix = TestTags.HISTORY_DAY_BAR_PREFIX,
        modifier = Modifier.padding(top = BarsTopPadding),
        height = BarsHeight,
        maxValue = 1.0,
    )
}

@Composable
private fun DayDetail(day: SelectedDay, actions: HistoryActions) {
    Column(modifier = Modifier.fillMaxWidth().testTag(TestTags.HISTORY_DAY_DETAIL_PREFIX + day.date)) {
        day.items.forEach { item ->
            val tag = item.tags.firstOrNull()
            ExpenseRow(
                title = item.note.ifBlank { tag?.name ?: stringResource(R.string.history_no_note) },
                subtitle = item.tags.joinToString(TAG_SEPARATOR) { it.name }
                    .ifEmpty { stringResource(R.string.history_untagged) },
                amount = item.amount,
                avatarColor = tag?.color() ?: FallbackTagColor,
                icon = tagGlyph(tag),
                muted = item.isTransfer,
                modifier = Modifier.fillMaxWidth().testTag(TestTags.EXPENSE_ROW_PREFIX + item.id),
                onClick = { actions.onOpen(item.id) },
            )
        }
    }
}
