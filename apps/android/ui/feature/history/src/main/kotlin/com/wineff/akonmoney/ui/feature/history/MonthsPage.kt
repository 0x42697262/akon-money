package com.wineff.akonmoney.ui.feature.history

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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.format.DateTimeFormatter

private val CardShape = RoundedCornerShape(16.dp)
private val CardPadding = 16.dp
private val CardSpacing = 12.dp
private val BarsHeight = 44.dp
private val BarsTopPadding = 8.dp
private val BarSpacing = 2.dp
private val BarShape = RoundedCornerShape(topStart = 2.dp, topEnd = 2.dp)
private const val MIN_BAR_FRACTION = 0.04f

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

@Composable
private fun MonthCardView(card: MonthCard, actions: HistoryActions) {
    Surface(
        onClick = { actions.onShowMonth(card.month) },
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .testTag(TestTags.HISTORY_MONTH_PREFIX + card.month),
        shape = CardShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(modifier = Modifier.padding(CardPadding)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = monthTitle(card),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                card.change?.let { change ->
                    Text(
                        text = change,
                        style = MaterialTheme.typography.labelMedium,
                        color =
                        when (card.trend) {
                            Trend.Up -> MaterialTheme.akonColors.warn
                            Trend.Down -> MaterialTheme.akonColors.good
                            Trend.Flat -> MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
            AmountText(
                text = card.total,
                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
            )
            DayBars(card.bars, actions)
        }
    }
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
private fun DayBars(bars: List<DayBar>, actions: HistoryActions) {
    Row(
        modifier = Modifier.fillMaxWidth().height(BarsHeight).padding(top = BarsTopPadding),
        horizontalArrangement = Arrangement.spacedBy(BarSpacing),
    ) {
        bars.forEach { bar ->
            Box(
                modifier =
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .testTag(TestTags.HISTORY_DAY_BAR_PREFIX + bar.date)
                    .clickable(enabled = !bar.isFuture && bar.fraction > 0f) { actions.onShowDay(bar.date) },
                contentAlignment = Alignment.BottomCenter,
            ) {
                Box(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(bar.fraction.coerceAtLeast(MIN_BAR_FRACTION))
                        .clip(BarShape)
                        .background(
                            when {
                                bar.isFuture || bar.fraction == 0f -> MaterialTheme.colorScheme.surfaceVariant
                                bar.isHigh -> MaterialTheme.colorScheme.error
                                else -> MaterialTheme.colorScheme.primary
                            },
                        ),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    if (bar.mutedFraction > 0f && !bar.isFuture) {
                        Box(
                            modifier =
                            Modifier
                                .fillMaxWidth()
                                .fillMaxHeight(bar.mutedFraction / bar.fraction)
                                .background(MaterialTheme.colorScheme.outline),
                        )
                    }
                }
            }
        }
    }
}
