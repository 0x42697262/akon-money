package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.amountSmall
import com.wineff.akonmoney.ui.core.theme.padding
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

private val SectionSpacing = 16.dp
private val LabelSpacing = 8.dp
private val ChipSpacing = 8.dp
private val SortSpacing = 4.dp
private val ChipIconSize = 18.dp
private val LegendIconSize = 14.dp
private val SheetBottomPadding = 16.dp

private val PERIODS = listOf(Period.All, Period.ThisMonth, Period.LastMonth, Period.ThreeMonths)
private val SORTS = ExpenseSort.entries
private val CUSTOM_PERIODS = setOf(Period.Custom, Period.Month, Period.Week, Period.Day)
private val GROUPS = listOf(HistoryGroup.None, HistoryGroup.Month, HistoryGroup.Week, HistoryGroup.Day)

@Composable
internal fun FilterSheet(state: HistoryState, actions: HistoryActions) {
    AdaptiveSheet(onDismissRequest = actions.onDismissDialog) {
        FilterSheetContent(state, actions)
    }
}

@Composable
fun FilterSheetContent(state: HistoryState, actions: HistoryActions, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    var pickingDates by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = SheetBottomPadding)
            .testTag(TestTags.HISTORY_FILTER_SHEET),
        verticalArrangement = Arrangement.spacedBy(SectionSpacing),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.history_filter_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            TextButton(onClick = actions.onReset) { Text(text = stringResource(R.string.history_filter_reset)) }
        }
        PeriodSection(state.filter, state.today, onCustom = { pickingDates = true }, actions = actions)
        TagSection(state, expanded, onToggleExpanded = { expanded = !expanded }, actions = actions)
        if (state.options.maxAmountMinor > 0) AmountSection(state, actions)
        if (state.filter.isGrouped) GroupSection(state.group, actions)
        SortSection(state.filter.sort, actions)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Button(onClick = actions.onDismissDialog, modifier = Modifier.testTag(TestTags.HISTORY_SHOW_RESULTS)) {
                Text(
                    text =
                    pluralStringResource(R.plurals.history_show_results, state.total.toInt(), state.total.toInt()),
                )
            }
        }
    }
    if (pickingDates) {
        DateRangeDialog(
            filter = state.filter,
            onDismiss = { pickingDates = false },
            onConfirm = { from, to ->
                pickingDates = false
                actions.onCustomRange(from, to)
            },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(bottom = LabelSpacing),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun PeriodSection(filter: HistoryFilter, today: LocalDate, onCustom: () -> Unit, actions: HistoryActions) {
    Column {
        SectionLabel(stringResource(R.string.history_period))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            PERIODS.forEach { period ->
                FilterChip(
                    selected = filter.period == period,
                    onClick = { actions.onPeriod(period) },
                    label = { Text(text = periodLabel(period, null, null, today)) },
                )
            }
            val custom = filter.period in CUSTOM_PERIODS
            FilterChip(
                selected = custom,
                onClick = onCustom,
                label = {
                    Text(
                        text =
                        if (custom) {
                            periodLabel(filter.period, filter.from, filter.to, today)
                        } else {
                            stringResource(R.string.history_period_custom)
                        },
                    )
                },
                leadingIcon = { Icon(AkonIcons.DateRange, contentDescription = null, Modifier.size(ChipIconSize)) },
            )
        }
    }
}

@Composable
private fun TagSection(state: HistoryState, expanded: Boolean, onToggleExpanded: () -> Unit, actions: HistoryActions) {
    val options = state.options
    Column {
        SectionLabel(stringResource(R.string.history_tags))
        if (expanded) {
            options.groups.forEach { group ->
                Text(
                    text = group.category,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
                    group.tags.forEach { tag -> TriStateChip(tag, state.filter.tagState(tag.id), actions) }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            if (!expanded) {
                options.quickTags.forEach { tag ->
                    TriStateChip(tag, state.filter.tagState(tag.id), actions)
                }
            }
            FilterChip(
                selected = false,
                onClick = onToggleExpanded,
                label = {
                    Text(
                        text =
                        if (expanded) {
                            stringResource(R.string.history_fewer_tags)
                        } else {
                            stringResource(R.string.history_all_tags, options.tagCount)
                        },
                    )
                },
                modifier = Modifier.testTag(TestTags.HISTORY_FILTER_ALL_TAGS),
                leadingIcon = { Icon(AkonIcons.ExpandMore, contentDescription = null, Modifier.size(ChipIconSize)) },
            )
        }
        TagLegend()
    }
}

@Composable
private fun TriStateChip(tag: Tag, state: TagFilterState, actions: HistoryActions) {
    val exclude = state == TagFilterState.Exclude
    val error = MaterialTheme.colorScheme.error
    FilterChip(
        selected = state == TagFilterState.Include,
        onClick = { actions.onCycleTag(tag.id) },
        label = { Text(text = tag.name) },
        modifier = Modifier.testTag(TestTags.HISTORY_FILTER_TAG_PREFIX + tag.id),
        leadingIcon =
        when (state) {
            TagFilterState.Include -> {
                { Icon(AkonIcons.Check, contentDescription = null, Modifier.size(ChipIconSize)) }
            }

            TagFilterState.Exclude -> {
                { Icon(AkonIcons.Block, contentDescription = null, Modifier.size(ChipIconSize), tint = error) }
            }

            TagFilterState.Off -> null
        },
        colors = if (exclude) {
            FilterChipDefaults.filterChipColors(
                labelColor = error,
            )
        } else {
            FilterChipDefaults.filterChipColors()
        },
        border =
        if (exclude) {
            BorderStroke(1.dp, error)
        } else {
            FilterChipDefaults.filterChipBorder(enabled = true, selected = state == TagFilterState.Include)
        },
    )
}

@Composable
private fun TagLegend() {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(LabelSpacing)) {
        Icon(AkonIcons.Check, contentDescription = null, Modifier.size(LegendIconSize))
        Text(text = stringResource(R.string.history_legend_include), style = MaterialTheme.typography.labelSmall)
        Spacer(Modifier.size(LabelSpacing))
        Icon(
            AkonIcons.Block,
            contentDescription = null,
            Modifier.size(LegendIconSize),
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = stringResource(R.string.history_legend_exclude),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun AmountSection(state: HistoryState, actions: HistoryActions) {
    val options = state.options
    val max = options.maxAmountMinor
    val exponent = options.currency.exponent
    val committed = positionOf(state.filter.minAmountMinor, max, 0f)..positionOf(state.filter.maxAmountMinor, max, 1f)
    var dragging by remember(committed) { mutableStateOf(committed) }
    val low = amountAt(dragging.start, max, exponent) ?: 0L
    val high = amountAt(dragging.endInclusive, max, exponent) ?: max
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = stringResource(R.string.history_amount),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            AmountText(
                text =
                amountLabel(
                    formatMoney(low, options.currency, FractionMode.Auto),
                    formatMoney(high, options.currency, FractionMode.Auto),
                ),
                style = MaterialTheme.typography.amountSmall,
            )
        }
        RangeSlider(
            value = dragging,
            onValueChange = { dragging = it },
            onValueChangeFinished = {
                actions.onAmount(
                    amountAt(dragging.start, max, exponent)?.takeIf { dragging.start > 0f },
                    amountAt(dragging.endInclusive, max, exponent)?.takeIf { dragging.endInclusive < 1f },
                )
            },
        )
    }
}

@Composable
private fun GroupSection(group: TimelineGroup, actions: HistoryActions) {
    Column {
        SectionLabel(stringResource(R.string.history_group))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            GROUPS.forEachIndexed { index, option ->
                SegmentedButton(
                    selected =
                    group == option.toTimeline() || (group == TimelineGroup.Plain && option == HistoryGroup.None),
                    onClick = { actions.onGroup(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, GROUPS.size),
                    modifier = Modifier.testTag(TestTags.HISTORY_GROUP_PREFIX + option.name.lowercase()),
                    label = { Text(text = groupLabel(option)) },
                )
            }
        }
    }
}

@Composable
private fun groupLabel(group: HistoryGroup): String = stringResource(
    when (group) {
        HistoryGroup.None -> R.string.history_group_none
        HistoryGroup.Day -> R.string.history_group_day
        HistoryGroup.Week -> R.string.history_group_week
        HistoryGroup.Month -> R.string.history_group_month
    },
)

@Composable
private fun SortSection(sort: ExpenseSort, actions: HistoryActions) {
    Column {
        SectionLabel(stringResource(R.string.history_sort))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(SortSpacing)) {
            SORTS.forEach { option ->
                FilterChip(
                    selected = sort == option,
                    onClick = { actions.onSort(option) },
                    label = { Text(text = sortLabel(option), style = MaterialTheme.typography.labelMedium) },
                )
            }
        }
    }
}

@Composable
private fun DateRangeDialog(filter: HistoryFilter, onDismiss: () -> Unit, onConfirm: (LocalDate, LocalDate) -> Unit) {
    val state =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = filter.from?.toEpochMillis(),
            initialSelectedEndDateMillis = filter.to?.toEpochMillis(),
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val start = state.selectedStartDateMillis
                    if (start != null) {
                        onConfirm(start.toLocalDate(), (state.selectedEndDateMillis ?: start).toLocalDate())
                    }
                },
            ) { Text(text = stringResource(R.string.history_ok)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DateRangePicker(state = state, title = { Text(text = stringResource(R.string.history_pick_dates)) })
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
