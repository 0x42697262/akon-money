package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.ResetSettingDialog
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.chart.BarSelection
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.InsightIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

private val ChipSpacing = 8.dp
private val ListBottom = 16.dp
private const val KEY_RANGES = "ranges"
private const val KEY_PERIOD = "period"

@Stable
class InsightsActions(
    val onTab: (InsightsTab) -> Unit = {},
    val onRange: (InsightsRange) -> Unit = {},
    val onOpenDates: () -> Unit = {},
    val onCustomRange: (LocalDate, LocalDate) -> Unit = { _, _ -> },
    val onDismiss: () -> Unit = {},
    val onConfirmReset: () -> Unit = {},
    val onGroupBy: (GroupBy) -> Unit = {},
    val onOpen: (InsightTarget) -> Unit = {},
    val onSelectMonths: (BarSelection) -> Unit = {},
    val onSelectWeekdays: (BarSelection) -> Unit = {},
    val onSelectDay: (LocalDate?) -> Unit = {},
    val onOpenReport: (ReportKind) -> Unit = {},
    val onRetryReport: (ReportKind) -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun InsightsContent(state: InsightsState, actions: InsightsActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.insights_title),
                actions = {
                    IconButton(onClick = actions.onOpenDates, modifier = Modifier.testTag(TestTags.INSIGHTS_DATES)) {
                        Icon(
                            InsightIcons.CalendarToday,
                            contentDescription = stringResource(R.string.insights_custom_range),
                        )
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            InsightsTabs(state.tab, actions.onTab)
            when {
                state.load == LoadState.Loading -> LoadingScreen()

                state.load == LoadState.Error -> ErrorScreen(actions.onRetry)

                state.empty ->
                    EmptyScreen(
                        title = stringResource(R.string.insights_empty_title),
                        message = stringResource(R.string.insights_empty_message),
                        icon = AkonIcons.Insights,
                    )

                else -> InsightsList(state, actions)
            }
        }
    }
    if (state.dialog == InsightsDialog.CustomRange) CustomRangeDialog(state, actions)
    if (state.dialog is InsightsDialog.ConfirmResetFilters) {
        ResetSettingDialog(
            title = stringResource(R.string.insights_filters_reset_title),
            text = stringResource(R.string.insights_filters_reset_text),
            onConfirm = actions.onConfirmReset,
            onDismiss = actions.onDismiss,
        )
    }
}

@Composable
private fun InsightsTabs(selected: InsightsTab, onTab: (InsightsTab) -> Unit) {
    PrimaryScrollableTabRow(selectedTabIndex = selected.ordinal, edgePadding = MaterialTheme.padding.small) {
        InsightsTab.entries.forEach { tab ->
            Tab(
                selected = tab == selected,
                onClick = { onTab(tab) },
                modifier = Modifier.testTag(TestTags.INSIGHTS_TAB_PREFIX + tab.name.lowercase()),
                text = { Text(text = stringResource(tab.title())) },
            )
        }
    }
}

private fun InsightsTab.title(): Int = when (this) {
    InsightsTab.Overview -> R.string.insights_tab_overview
    InsightsTab.Categories -> R.string.insights_tab_categories
    InsightsTab.Trends -> R.string.insights_tab_trends
    InsightsTab.Days -> R.string.insights_tab_days
    InsightsTab.Reports -> R.string.insights_tab_reports
}

internal fun InsightsRange.title(): Int = when (this) {
    InsightsRange.All -> R.string.insights_range_all
    InsightsRange.ThisMonth -> R.string.insights_range_this_month
    InsightsRange.LastMonth -> R.string.insights_range_last_month
    InsightsRange.ThreeMonths -> R.string.insights_range_three_months
    InsightsRange.TwelveMonths -> R.string.insights_range_twelve_months
    InsightsRange.Custom -> R.string.insights_range_custom
}

@Composable
private fun InsightsList(state: InsightsState, actions: InsightsActions) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag(TestTags.INSIGHTS_LIST),
        contentPadding = PaddingValues(bottom = ListBottom),
    ) {
        if (state.tab != InsightsTab.Reports) {
            item(key = KEY_RANGES) { RangeChips(state.range, actions.onRange) }
            item(key = KEY_PERIOD) {
                HintText(
                    text = periodLine(state),
                    modifier =
                    Modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
                )
            }
        }
        tabContent(state, actions)
    }
}

private fun LazyListScope.tabContent(state: InsightsState, actions: InsightsActions) {
    when (state.tab) {
        InsightsTab.Overview -> state.overview?.let { overviewTab(it, state, actions) }

        InsightsTab.Categories -> categoriesTab(state.categories, state.groupBy, actions)

        InsightsTab.Trends -> state.trends?.let { trendsTab(it, state, actions) }

        InsightsTab.Days -> state.days?.let { daysTab(it, state, actions) }

        InsightsTab.Reports ->
            reportsTab(
                state.reports,
                state.inflation,
                state.projection,
                state.compare,
                state.unusual,
                state.momentum,
                state.impulse,
                state.scenarios,
                actions.onOpenReport,
                actions.onRetryReport,
            )
    }
}

@Composable
private fun periodLine(state: InsightsState): String {
    val months = state.selectedMonths
    if (months.isNotEmpty()) {
        val pattern =
            if (months.size == 1) DateSkeleton.MonthYear else DateSkeleton.ShortMonthYear
        val format = DateFormats.formatter(pattern, currentLocale())
        return stringResource(
            R.string.insights_selected_month,
            months.joinToString(InsightsConstants.LIST_SEPARATOR) { it.format(format) },
        )
    }
    return stringResource(R.string.insights_period_line, stringResource(state.range.title()), span(state))
}

@Composable
private fun span(state: InsightsState): String {
    val pattern =
        if (state.from.year == state.to.year) DateSkeleton.Day else DateSkeleton.DayYear
    val format = DateFormats.formatter(pattern, currentLocale())
    return stringResource(R.string.insights_period_span, state.from.format(format), state.to.format(format))
}

@Composable
private fun RangeChips(selected: InsightsRange, onRange: (InsightsRange) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
    ) {
        InsightsRange.entries.forEach { range ->
            FilterChip(
                selected = range == selected,
                onClick = { onRange(range) },
                modifier = Modifier.testTag(TestTags.INSIGHTS_RANGE_PREFIX + range.name.lowercase()),
                label = { Text(text = stringResource(range.title())) },
            )
        }
    }
}

@Composable
private fun CustomRangeDialog(state: InsightsState, actions: InsightsActions) {
    val picker =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = state.from.toEpochMillis(),
            initialSelectedEndDateMillis = state.to.toEpochMillis(),
        )
    DatePickerDialog(
        onDismissRequest = actions.onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val start = picker.selectedStartDateMillis
                    if (start != null) {
                        actions.onCustomRange(
                            start.toLocalDate(),
                            (picker.selectedEndDateMillis ?: start).toLocalDate(),
                        )
                    }
                },
            ) { Text(text = stringResource(R.string.insights_custom_range)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DateRangePicker(state = picker, title = { Text(text = stringResource(R.string.insights_custom_range)) })
    }
}

private fun LocalDate.toEpochMillis(): Long? =
    takeIf { it != LocalDate.MIN }?.atStartOfDay(ZoneOffset.UTC)?.toInstant()?.toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
