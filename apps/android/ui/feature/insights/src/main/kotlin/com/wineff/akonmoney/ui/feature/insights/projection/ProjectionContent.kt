package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.PageTabs
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.chart.BarGroup
import com.wineff.akonmoney.ui.core.components.chart.ForecastChart
import com.wineff.akonmoney.ui.core.components.chart.ForecastLegend
import com.wineff.akonmoney.ui.core.components.chart.ForecastLine
import com.wineff.akonmoney.ui.core.components.chart.GroupedBarChart
import com.wineff.akonmoney.ui.core.components.chart.monthAxisLabel
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.R

private val ListBottom = 16.dp
private val RowGap = 8.dp
private val RowVertical = 6.dp
private val DotSize = 8.dp
private val MethodMinHeight = 48.dp
private val MethodLabelInset = 32.dp
private val SparkWidth = 54.dp
private val SparkHeight = 28.dp
private val SparkBarGap = 2.dp
private val SparkMinHeight = 3.dp
private val SparkCorner = 2.dp
private val PeakCorner = 8.dp
private val PeakPadding = 6.dp
private const val PEAK_ALPHA = 0.08f
private const val BADGE_ALPHA = 0.18f
private const val KEY_TABS = "tabs"
private const val KEY_METHOD = "method"
private const val KEY_NEXT = "next"
private const val KEY_FAN = "fan"
private const val KEY_CATEGORIES = "categories"
private const val KEY_ACCURACY = "accuracy"
private const val KEY_EMPTY = "empty"

@Composable
fun ProjectionContent(
    state: ProjectionState,
    actions: ProjectionActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    Scaffold(
        snackbarHostState = snackbarHostState,
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.projection_title),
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
            modifier = Modifier.fillMaxSize().testTag(TestTags.PROJECTION_LIST),
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = ListBottom),
        ) {
            val projection = state.projection
            if (state.empty || projection == null) {
                item(key = KEY_EMPTY) { EmptyCard() }
                return@LazyColumn
            }
            item(key = KEY_TABS) { Tabs(state.tab, actions.onTab) }
            when (state.tab) {
                ProjectionTab.Projection -> projectionTab(projection, state.method, actions)
                ProjectionTab.YearEnd -> state.yearEnd?.let { yearEndTab(it) }
            }
        }
    }
}

@Composable
private fun Tabs(tab: ProjectionTab, onTab: (ProjectionTab) -> Unit) {
    PageTabs(
        titles = ProjectionTab.entries.map { tabLabel(it) },
        selectedIndex = tab.ordinal,
        onSelect = { onTab(ProjectionTab.entries[it]) },
        modifier =
        Modifier
            .padding(vertical = MaterialTheme.padding.small)
            .testTag(TestTags.PROJECTION_TAB_PREFIX + tab.name),
    )
}

private fun LazyListScope.projectionTab(
    projection: ProjectionUi,
    method: ProjectionMethod,
    actions: ProjectionActions,
) {
    item(key = KEY_METHOD) { MethodToggle(method, actions.onMethod) }
    projection.next?.let { next -> item(key = KEY_NEXT) { NextMonthCard(next) } }
    item(key = KEY_FAN) { FanCard(projection.fan) }
    if (projection.categories.isNotEmpty()) {
        item(key = KEY_CATEGORIES) {
            InsightCard(title = stringResource(R.string.projection_categories_title)) {
                projection.categories.forEach { CategoryRow(it) }
            }
        }
    }
    item(key = KEY_ACCURACY) { AccuracyCard(projection, actions.onRecord) }
}

@Composable
private fun MethodToggle(method: ProjectionMethod, onMethod: (ProjectionMethod) -> Unit) {
    val style = MaterialTheme.typography.labelMedium
    val measurer = rememberTextMeasurer()
    val labels = ProjectionMethod.entries.map { methodLabel(it) }
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium)) {
        val slot = constraints.maxWidth / labels.size
        val inset = with(LocalDensity.current) { MethodLabelInset.roundToPx() }
        val fits = labels.all { measurer.measure(it, style, maxLines = 1).size.width + inset <= slot }
        if (fits) {
            MethodSegments(method, onMethod)
        } else {
            MethodList(method, onMethod)
        }
    }
}

@Composable
private fun MethodList(method: ProjectionMethod, onMethod: (ProjectionMethod) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().selectableGroup()) {
        ProjectionMethod.entries.forEach { option ->
            Row(
                modifier =
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = MethodMinHeight)
                    .selectable(selected = method == option, onClick = { onMethod(option) }, role = Role.RadioButton)
                    .testTag(TestTags.PROJECTION_METHOD_PREFIX + option.name.lowercase()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                RadioButton(selected = method == option, onClick = null)
                Text(text = methodLabel(option), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun MethodSegments(method: ProjectionMethod, onMethod: (ProjectionMethod) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().heightIn(min = MethodMinHeight)) {
        ProjectionMethod.entries.forEachIndexed { index, option ->
            SegmentedButton(
                selected = method == option,
                onClick = { onMethod(option) },
                modifier = Modifier.testTag(TestTags.PROJECTION_METHOD_PREFIX + option.name.lowercase()),
                shape = SegmentedButtonDefaults.itemShape(index = index, count = ProjectionMethod.entries.size),
                icon = {},
            ) {
                Text(text = methodLabel(option), style = MaterialTheme.typography.labelMedium, maxLines = 1)
            }
        }
    }
}

@Composable
private fun NextMonthCard(next: NextMonthUi) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.PROJECTION_NEXT),
        title = stringResource(R.string.projection_card_title, projectionMonthLabel(next.month)),
    ) {
        Text(
            text = stringResource(R.string.projection_range, next.low, next.high),
            style = MaterialTheme.typography.headlineSmall,
        )
        HintText(stringResource(R.string.projection_central, next.central, next.direction))
    }
}

@Composable
private fun FanCard(fan: FanUi) {
    val locale = currentLocale()
    val actualMonths = fan.actual.count { it != null }
    val target = fan.months.getOrNull(actualMonths)
    val description =
        stringResource(
            R.string.projection_fan_description,
            actualMonths,
            fan.nextCentral.orEmpty(),
            target?.let { projectionMonthLabel(it) }.orEmpty(),
        )
    InsightCard(title = stringResource(R.string.projection_fan_title)) {
        ForecastChart(
            line =
            ForecastLine(
                labels = fan.months.map { monthAxisLabel(it, locale) },
                actual = fan.actual,
                projection = fan.projection,
                low = fan.low,
                high = fan.high,
            ),
            legend =
            ForecastLegend(
                actual = stringResource(R.string.projection_legend_actual),
                projection = stringResource(R.string.projection_legend_projection),
                band = stringResource(R.string.projection_legend_band),
            ),
            description = description,
            chartTestTag = TestTags.PROJECTION_FAN,
        )
    }
}

@Composable
private fun CategoryRow(row: CategoryProjectionUi) {
    val peakColor = MaterialTheme.colorScheme.error
    val largeText = LocalDensity.current.fontScale > 1f
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(PeakCorner))
            .then(
                if (row.newPeak) {
                    Modifier.background(peakColor.copy(alpha = PEAK_ALPHA)).padding(horizontal = PeakPadding)
                } else {
                    Modifier
                },
            ).padding(vertical = RowVertical)
            .testTag(TestTags.PROJECTION_CATEGORY_PREFIX + row.name),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(RowGap),
    ) {
        Box(modifier = Modifier.size(DotSize).clip(CircleShape).background(tagColor(row.color)))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = row.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (row.newPeak && largeText) PeakPill(peakColor)
        }
        Sparkline(row.recent)
        AmountText(text = row.projected)
        if (row.newPeak && !largeText) PeakPill(peakColor)
    }
}

@Composable
private fun PeakPill(color: Color) {
    Pill(
        text = stringResource(R.string.projection_new_peak),
        color = color.copy(alpha = BADGE_ALPHA),
        contentColor = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun Sparkline(values: List<Float>) {
    val color = MaterialTheme.colorScheme.outline
    Canvas(modifier = Modifier.size(SparkWidth, SparkHeight)) {
        if (values.isEmpty()) return@Canvas
        val gap = SparkBarGap.toPx()
        val width = (size.width - gap * (values.size - 1)) / values.size
        values.forEachIndexed { index, fraction ->
            val height = maxOf(SparkMinHeight.toPx(), size.height * fraction.coerceIn(0f, 1f))
            drawRoundRect(
                color = color,
                topLeft = Offset(index * (width + gap), size.height - height),
                size = Size(width, height),
                cornerRadius = CornerRadius(SparkCorner.toPx()),
            )
        }
    }
}

@Composable
private fun AccuracyCard(projection: ProjectionUi, onRecord: () -> Unit) {
    val locale = currentLocale()
    InsightCard(
        modifier = Modifier.testTag(TestTags.PROJECTION_ACCURACY),
        title = stringResource(R.string.projection_accuracy_title),
        trailing = {
            FilledTonalButton(
                onClick = onRecord,
                enabled = projection.next != null,
                modifier = Modifier.testTag(TestTags.PROJECTION_RECORD),
            ) { Text(stringResource(R.string.projection_record)) }
        },
    ) {
        HintText(stringResource(R.string.projection_accuracy_hint))
        if (projection.accuracy.isEmpty()) {
            Text(text = stringResource(R.string.projection_accuracy_empty), style = MaterialTheme.typography.bodyMedium)
        } else {
            GroupedBarChart(
                groups = projection.accuracy.map {
                    BarGroup(monthAxisLabel(it.month, locale), it.projected, it.actual)
                },
                firstLabel = stringResource(R.string.projection_legend_projected),
                secondLabel = stringResource(R.string.projection_legend_actual),
                description = stringResource(R.string.projection_accuracy_description, projection.accuracy.size),
                chartTestTag = TestTags.PROJECTION_ACCURACY_CHART,
            )
        }
        if (projection.recordedCount > 0) {
            HintText(
                pluralStringResource(
                    R.plurals.projection_recorded_count,
                    projection.recordedCount,
                    projection.recordedCount,
                ),
            )
        }
    }
}

@Composable
private fun EmptyCard() {
    InsightCard(modifier = Modifier.testTag(TestTags.PROJECTION_EMPTY)) {
        Text(text = stringResource(R.string.projection_empty), style = MaterialTheme.typography.bodyMedium)
    }
}
