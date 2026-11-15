package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.FallbackTagColor
import com.wineff.akonmoney.ui.core.components.PaceCard
import com.wineff.akonmoney.ui.core.components.PaceTrend
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.theme.amountSmall
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.format.TextStyle

private val ShareBarHeight = 12.dp
private val ShareBarShape = RoundedCornerShape(6.dp)
private val LegendDotSize = 10.dp
private val LegendSpacing = 6.dp
private val LegendColumnGap = 16.dp
private const val LEGEND_COLUMNS = 2
private const val KEY_PACE = "pace"
private const val KEY_WHERE = "where"
private const val KEY_TODAY = "today"
private const val KEY_TODAY_EMPTY = "today-empty"

@Composable
internal fun PacePage(state: HomeState, actions: HomeActions, contentPadding: PaddingValues) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(0.dp),
    ) {
        state.pace?.let { pace ->
            item(key = KEY_PACE) {
                PaceSummaryCard(pace = pace, onClick = actions.onOpenInsights)
            }
        }
        item(key = KEY_WHERE) {
            WhereItWentCard(
                whereItWent = state.whereItWent,
                onOpenInsights = actions.onOpenInsights,
                modifier = Modifier.padding(top = CardSpacing),
            )
        }
        item(key = KEY_TODAY) {
            DayHeader(label = stringResource(R.string.home_today), total = state.todayTotal)
        }
        if (state.todayExpenses.isEmpty()) {
            item(key = KEY_TODAY_EMPTY) { HintText(text = stringResource(R.string.home_today_empty)) }
        }
        items(state.todayExpenses, key = { it.id }) { item ->
            HomeExpenseRow(
                item = item,
                showId = state.showTransactionIds,
                onOpen = actions.onOpenExpense,
                onDelete = actions.onDelete,
            )
        }
    }
}

@Composable
private fun PaceSummaryCard(pace: PaceSummary, onClick: () -> Unit) {
    val locale = currentLocale()
    val change = pace.change
    val percent = pace.changePercent
    PaceCard(
        title = stringResource(R.string.home_pace_title, pace.dayOfMonth, pace.daysInMonth),
        amount = pace.spent,
        change = if (change != null &&
            percent != null
        ) {
            stringResource(R.string.home_pace_change, change, percent)
        } else {
            ""
        },
        changeSuffix =
        if (change != null) {
            stringResource(
                R.string.home_pace_change_suffix,
                pace.previousMonth.month.getDisplayName(TextStyle.FULL, locale),
                pace.dayOfMonth,
            )
        } else {
            stringResource(R.string.home_pace_no_previous)
        },
        trend =
        when (pace.trend) {
            Trend.Up -> PaceTrend.Up
            Trend.Down -> PaceTrend.Down
            Trend.Flat -> PaceTrend.Flat
        },
        progress = pace.progress,
        tick = pace.tick,
        footerStart = stringResource(R.string.home_pace_projection, pace.projected),
        footerEnd =
        pace.previousTotal?.let {
            stringResource(
                R.string.home_pace_previous_total,
                pace.previousMonth.month.getDisplayName(TextStyle.SHORT, locale),
                it,
            )
        }.orEmpty(),
        modifier = Modifier.fillMaxWidth().padding(
            horizontal = MaterialTheme.padding.medium,
        ).testTag(TestTags.HOME_PACE_AMOUNT),
        onClick = onClick,
    )
}

@Composable
private fun WhereItWentCard(whereItWent: WhereItWent, onOpenInsights: () -> Unit, modifier: Modifier = Modifier) {
    HomeCard(modifier = modifier) {
        Column {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.home_where_it_went),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    text = stringResource(R.string.home_insights_link),
                    modifier = Modifier.clickable(onClick = onOpenInsights),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Spacer(modifier = Modifier.height(CardSpacing))
            if (whereItWent.slices.isEmpty()) {
                Text(
                    text = stringResource(R.string.home_where_it_went_empty),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                ShareBar(whereItWent)
                Spacer(modifier = Modifier.height(CardSpacing))
                Legend(whereItWent.slices)
            }
        }
    }
}

@Composable
private fun ShareBar(whereItWent: WhereItWent) {
    Row(modifier = Modifier.fillMaxWidth().height(ShareBarHeight).clip(ShareBarShape)) {
        whereItWent.slices.forEach { slice ->
            if (slice.fraction > 0f) {
                Box(modifier = Modifier.weight(slice.fraction).fillMaxSize().background(tagColor(slice.color)))
            }
        }
        if (whereItWent.restFraction > 0f) {
            Box(modifier = Modifier.weight(whereItWent.restFraction).fillMaxSize().background(FallbackTagColor))
        }
    }
}

@Composable
private fun Legend(slices: List<ShareSlice>) {
    Column(verticalArrangement = Arrangement.spacedBy(LegendSpacing)) {
        slices.chunked(LEGEND_COLUMNS).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(LegendColumnGap)) {
                row.forEach { slice -> LegendEntry(slice, Modifier.weight(1f)) }
                repeat(LEGEND_COLUMNS - row.size) { Spacer(modifier = Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun LegendEntry(slice: ShareSlice, modifier: Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.size(LegendDotSize).background(tagColor(slice.color), CircleShape))
        Text(
            text = slice.name,
            modifier = Modifier.weight(1f).padding(start = LegendSpacing),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        AmountText(text = slice.amount, style = MaterialTheme.typography.amountSmall)
    }
}
