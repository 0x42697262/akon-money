package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.DropdownMenu
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.TagChipIcon
import com.wineff.akonmoney.ui.core.components.chart.LineSeries
import com.wineff.akonmoney.ui.core.components.chart.MultiLine
import com.wineff.akonmoney.ui.core.components.chart.MultiLineChart
import com.wineff.akonmoney.ui.core.components.chart.monthAxisLabel
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.title

private val ListBottom = 16.dp
private val ChipSpacing = 8.dp
private val ChipIconSize = 18.dp
private val RowVertical = 8.dp
private val RowGap = 12.dp
private val AvatarSize = 32.dp
private val AvatarGlyphSize = 18.dp
private val ShareBarHeight = 4.dp
private val ShareBarTop = 6.dp
private const val SHARE_TRACK_ALPHA = 0.12f
private const val KEY_PERIOD = "period"
private const val KEY_TAGS = "tags"
private const val KEY_EMPTY = "empty"
private const val KEY_TABLE = "table"
private const val KEY_TREND = "trend"

@Composable
fun CompareContent(state: CompareState, actions: CompareActions, initialTrendPoint: Int? = null) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.compare_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
    ) { padding ->
        if (state.loading) {
            LoadingScreen(Modifier.padding(padding))
            return@Scaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.COMPARE_LIST),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
        ) {
            item(key = KEY_PERIOD) { PeriodChip(state, actions.onRange) }
            item(key = KEY_TAGS) { TagChips(state, actions) }
            if (state.empty) {
                item(key = KEY_EMPTY) { EmptyCard() }
            } else {
                comparison(state, initialTrendPoint)
            }
        }
    }
    CompareDialogs(state, actions)
}

private fun LazyListScope.comparison(state: CompareState, initialTrendPoint: Int?) {
    item(key = KEY_TABLE) {
        InsightCard(modifier = Modifier.testTag(TestTags.COMPARE_TABLE)) {
            state.rows.forEach { CompareRow(it) }
            HintText(stringResource(R.string.compare_share_note))
        }
    }
    state.trend?.let { trend -> item(key = KEY_TREND) { TrendCard(trend, initialTrendPoint) } }
}

@Composable
private fun PeriodChip(state: CompareState, onRange: (InsightsRange) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box(modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium)) {
        FilterChip(
            selected = true,
            onClick = { open = true },
            modifier = Modifier.testTag(TestTags.COMPARE_PERIOD),
            label = { Text(text = periodChipLabel(state)) },
            leadingIcon = {
                Icon(AkonIcons.DateRange, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
            trailingIcon = {
                Icon(AkonIcons.ExpandMore, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            InsightsRange.entries.forEach { range ->
                DropdownMenuItem(
                    text = { Text(text = stringResource(range.title())) },
                    onClick = {
                        open = false
                        onRange(range)
                    },
                    modifier = Modifier.testTag(TestTags.COMPARE_RANGE_PREFIX + range.name.lowercase()),
                    trailingIcon = {
                        if (range == state.period.range) Icon(AkonIcons.Check, contentDescription = null)
                    },
                )
            }
        }
    }
}

@Composable
private fun TagChips(state: CompareState, actions: CompareActions) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
    ) {
        state.selected.forEach { tag ->
            InputChip(
                selected = false,
                onClick = { actions.onRemoveTag(tag.id) },
                modifier = Modifier.testTag(TestTags.COMPARE_CHIP_PREFIX + tag.id),
                label = { Text(text = tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { TagChipIcon(tag) },
                trailingIcon = {
                    Icon(
                        AkonIcons.Close,
                        contentDescription = stringResource(R.string.compare_remove_tag, tag.name),
                        modifier = Modifier.size(ChipIconSize),
                    )
                },
            )
        }
        AssistChip(
            onClick = actions.onAddTags,
            modifier = Modifier.testTag(TestTags.COMPARE_ADD),
            label = { Text(text = stringResource(R.string.compare_add_tags)) },
            leadingIcon = { Icon(AkonIcons.Add, contentDescription = null, modifier = Modifier.size(ChipIconSize)) },
        )
    }
}

@Composable
private fun CompareRow(row: CompareRowUi) {
    val color = row.tag.color()
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(vertical = RowVertical)
            .testTag(TestTags.COMPARE_ROW_PREFIX + row.tag.id),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        TagAvatar(
            color = color,
            icon = row.tag.glyph(),
            size = AvatarSize,
            iconSize = AvatarGlyphSize,
            tint = pillTextColor(color).color(),
        )
        Column(modifier = Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = row.tag.name,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                AmountText(text = row.total)
            }
            HintText(
                stringResource(
                    R.string.compare_row_detail,
                    row.average,
                    pluralStringResource(R.plurals.compare_expense_count, row.count.toInt(), row.count),
                    row.share,
                ),
            )
            ShareBar(row.shareFraction, color)
        }
    }
}

@Composable
private fun ShareBar(fraction: Float, color: Color) {
    Box(
        modifier =
        Modifier
            .padding(top = ShareBarTop)
            .fillMaxWidth()
            .height(ShareBarHeight)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = SHARE_TRACK_ALPHA)),
    ) {
        Box(modifier = Modifier.fillMaxWidth(fraction).height(ShareBarHeight).clip(CircleShape).background(color))
    }
}

@Composable
private fun TrendCard(trend: CompareTrendUi, initialPoint: Int?) {
    val locale = currentLocale()
    val line =
        MultiLine(
            axisLabels = trend.months.map { monthAxisLabel(it, locale) },
            titles = trend.months.map { compareMonthTitle(it) },
            series = trend.series.map { LineSeries(it.tag.name, it.tag.color(), it.values, it.texts) },
        )
    InsightCard(title = stringResource(R.string.compare_trend_title)) {
        MultiLineChart(
            line = line,
            description = stringResource(R.string.compare_trend_description, trend.series.size, trend.months.size),
            chartTestTag = TestTags.COMPARE_TREND,
            initialPoint = initialPoint,
        )
        HintText(stringResource(R.string.compare_trend_hint))
    }
}

@Composable
private fun EmptyCard() {
    InsightCard(modifier = Modifier.testTag(TestTags.COMPARE_EMPTY)) {
        Text(text = stringResource(R.string.compare_empty), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun CompareDialogs(state: CompareState, actions: CompareActions) {
    when (state.dialog) {
        CompareDialog.Picker ->
            TagPickerSheet(
                title = stringResource(R.string.compare_picker_title),
                groups = state.groups,
                state = state.picker ?: TagPickerState(emptyList()),
                actions = actions.picker,
            )

        CompareDialog.CustomRange -> CompareRangeDialog(state.from, state.to, actions)

        null -> Unit
    }
}
