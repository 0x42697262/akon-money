package com.wineff.akonmoney.ui.feature.insights.drill

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.DayHeader
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.components.row.ExpenseListRow
import com.wineff.akonmoney.ui.core.components.row.ExpenseRowData
import com.wineff.akonmoney.ui.core.components.row.clockTime
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.dayLabelText
import com.wineff.akonmoney.ui.core.format.is24HourClock
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.ChangeLabel
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.InsightsConstants
import com.wineff.akonmoney.ui.feature.insights.MonthBars
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.changeColor
import com.wineff.akonmoney.ui.feature.insights.monthOrNull
import com.wineff.akonmoney.ui.feature.insights.shortDate
import java.time.DayOfWeek
import java.time.format.TextStyle

private val ChipDot = 8.dp
private val ChipSpacing = 8.dp
private val ListBottom = 16.dp
private const val KEY_SUMMARY = "summary"
private const val KEY_TAGS = "tags"
private const val KEY_EMPTY = "empty"

@Stable
class DrillActions(
    val onBack: () -> Unit = {},
    val onHistory: () -> Unit = {},
    val onTag: (Long?) -> Unit = {},
    val onSelectMonths: (BarSelection) -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun DrillContent(state: DrillState, actions: DrillActions) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = drillTitle(state),
                navigateUp = actions.onBack,
                actions = {
                    if (state.history != null) {
                        IconButton(onClick = actions.onHistory, modifier = Modifier.testTag(TestTags.DRILL_HISTORY)) {
                            Icon(AkonIcons.History, contentDescription = stringResource(R.string.drill_open_history))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        when (state.load) {
            LoadState.Loading -> LoadingScreen(Modifier.padding(padding))
            LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))
            LoadState.Content, LoadState.Empty -> DrillList(state, actions, padding)
        }
    }
}

@Composable
private fun DrillList(state: DrillState, actions: DrillActions, padding: PaddingValues) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TestTags.DRILL_LIST),
        contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
    ) {
        item(key = KEY_SUMMARY) { Summary(state, actions.onSelectMonths) }
        if (state.tags.isNotEmpty()) item(key = KEY_TAGS) { TagChips(state, actions.onTag) }
        if (state.days.isEmpty()) item(key = KEY_EMPTY) { EmptyLine() }
        state.days.forEach { day ->
            item(key = "day_" + day.date) {
                DayHeader(label = dayLabelText(dayLabel(day.date, state.today, currentLocale())), total = day.total)
            }
            items(day.rows, key = { "row_" + it.id }) { row -> DrillRowItem(row) }
        }
    }
}

@Composable
private fun drillTitle(state: DrillState): String {
    val drill = state.drill
    val locale = currentLocale()
    val name =
        when (drill.kind) {
            InsightDrillKind.Weekday ->
                drill.key.toIntOrNull()?.let { DayOfWeek.of(it).getDisplayName(TextStyle.FULL, locale) } ?: drill.key

            InsightDrillKind.Month ->
                (state.selectedMonths.singleOrNull() ?: monthOrNull(drill.key))
                    ?.format(DateFormats.formatter(DateSkeleton.MonthYear, locale))
                    ?: drill.key

            InsightDrillKind.Tier -> stringResource(R.string.drill_tier, drill.key)

            else -> drill.key
        }
    if (drill.kind == InsightDrillKind.Month) return name
    val period =
        if (state.from.month == state.to.month && state.from.year == state.to.year) {
            state.from.format(DateFormats.formatter(DateSkeleton.Month, locale))
        } else {
            stringResource(R.string.insights_period_span, shortDate(state.from), shortDate(state.to))
        }
    return stringResource(R.string.drill_title, name, period)
}

@Composable
private fun Summary(state: DrillState, onSelectMonths: (BarSelection) -> Unit) {
    InsightCard {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = state.total,
                modifier = Modifier.weight(1f).testTag(TestTags.DRILL_TOTAL),
                style = MaterialTheme.typography.headlineMedium,
            )
            when (val change = state.change) {
                is ChangeLabel.Percent ->
                    Text(
                        text = stringResource(R.string.drill_vs_avg, change.text),
                        style = MaterialTheme.typography.labelMedium,
                        color = changeColor(change.trend),
                    )

                ChangeLabel.New ->
                    Text(
                        text = stringResource(R.string.drill_new),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                ChangeLabel.None -> Unit
            }
        }
        HintText(
            stringResource(
                R.string.drill_line,
                state.share,
                pluralStringResource(R.plurals.insights_count, state.count.toInt(), state.count.toInt()),
                state.average,
            ),
        )
        MonthBars(state.months, state.monthSelection, onSelectMonths, TestTags.DRILL_BAR_PREFIX)
    }
}

@Composable
private fun TagChips(state: DrillState, onTag: (Long?) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
    ) {
        FilterChip(
            selected = state.selectedTag == null,
            onClick = { onTag(null) },
            label = { Text(text = stringResource(R.string.drill_all_tags)) },
        )
        state.tags.forEach { tag ->
            FilterChip(
                selected = state.selectedTag == tag.id,
                onClick = { onTag(tag.id) },
                modifier = Modifier.testTag(TestTags.DRILL_TAG_PREFIX + tag.id),
                leadingIcon = { Box(modifier = Modifier.size(ChipDot).background(tagColor(tag.color), CircleShape)) },
                label = { Text(text = stringResource(R.string.drill_tag_chip, tag.name, tag.total)) },
            )
        }
    }
}

@Composable
private fun EmptyLine() {
    HintText(
        text = stringResource(R.string.drill_empty),
        modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium),
    )
}

@Composable
private fun DrillRowItem(row: DrillRow) {
    val locale = currentLocale()
    val is24Hour = is24HourClock()
    ExpenseListRow(
        data =
        ExpenseRowData(
            id = row.id,
            note = row.note,
            tags = row.tags,
            amount = row.amount,
            time = row.time?.let { clockTime(it, locale, is24Hour) },
            isTransfer = false,
        ),
        modifier = Modifier.fillMaxWidth().testTag(TestTags.EXPENSE_ROW_PREFIX + row.id),
    )
}
