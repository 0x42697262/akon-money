package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.Pill
import com.wineff.akonmoney.ui.core.components.chart.BarGroup
import com.wineff.akonmoney.ui.core.components.chart.ForecastChart
import com.wineff.akonmoney.ui.core.components.chart.ForecastLegend
import com.wineff.akonmoney.ui.core.components.chart.ForecastLine
import com.wineff.akonmoney.ui.core.components.chart.GroupedBarChart
import com.wineff.akonmoney.ui.core.components.chart.monthAxisLabel
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.FillBar
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightCard
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.LocalDate
import java.time.YearMonth

private val RowVertical = 6.dp
private val BarGap = 3.dp
private val AmountGap = 8.dp
private const val TRAFFIC_ALPHA = 0.18f
private const val PRIOR_ALPHA = 0.45f
private const val KEY_FORECAST = "year_forecast"
private const val KEY_PACE = "year_pace"
private const val KEY_CATEGORIES = "year_categories"
private const val KEY_REMAINING = "year_remaining"

internal fun LazyListScope.yearEndTab(year: YearEndUi) {
    item(key = KEY_FORECAST) { ForecastCard(year) }
    item(key = KEY_PACE) { PaceCard(year) }
    if (year.categories.isNotEmpty()) {
        item(key = KEY_CATEGORIES) {
            InsightCard(title = stringResource(R.string.year_end_categories_title)) {
                year.categories.forEach { YearCategoryRow(it) }
            }
        }
    }
    item(key = KEY_REMAINING) { RemainingCard(year) }
}

@Composable
private fun ForecastCard(year: YearEndUi) {
    InsightCard(
        modifier = Modifier.testTag(TestTags.YEAR_END_CARD),
        title = stringResource(R.string.year_end_title),
        trailing = {
            val color = trafficColor(year.traffic)
            Pill(
                text = trafficLabel(year.traffic, hasPrior = year.priorYear != null),
                color = color.copy(alpha = TRAFFIC_ALPHA),
                contentColor = color,
                style = MaterialTheme.typography.labelMedium,
            )
        },
    ) {
        Text(text = year.projectedAnnual, style = MaterialTheme.typography.headlineSmall)
        Text(text = stringResource(R.string.year_end_pace_text, year.year), style = MaterialTheme.typography.bodyMedium)
        HintText(stringResource(R.string.year_end_spent, year.spentPercent, year.asOfDay, year.daysInYear))
        HintText(stringResource(R.string.year_end_ytd, year.ytd))
        year.priorYear?.let { HintText(stringResource(R.string.year_end_prior, it)) }
    }
}

@Composable
private fun PaceCard(year: YearEndUi) {
    val locale = currentLocale()
    val pace = year.pace
    val labels =
        pace.days.mapIndexed { index, day ->
            val month = monthOfDay(pace.year, day)
            val previous = pace.days.getOrNull(index - 1)?.let { monthOfDay(pace.year, it) }
            if (month != null && month != previous) monthAxisLabel(month, locale) else ""
        }
    InsightCard(title = stringResource(R.string.year_end_pace_title)) {
        ForecastChart(
            line = ForecastLine(
                labels = labels,
                actual = pace.current,
                reference = pace.prior,
                projection = pace.projection,
            ),
            legend =
            ForecastLegend(
                actual = stringResource(R.string.year_end_legend_current),
                reference = stringResource(R.string.year_end_legend_prior),
                projection = stringResource(R.string.projection_legend_projection),
            ),
            description =
            stringResource(
                R.string.year_end_pace_description,
                year.asOfDay,
                year.daysInYear,
                year.projectedAnnual,
                year.year,
            ),
            chartTestTag = TestTags.YEAR_END_PACE,
        )
    }
}

private fun monthOfDay(year: Int, day: Int): YearMonth? =
    runCatching { YearMonth.from(LocalDate.ofYearDay(year, day)) }.getOrNull()

@Composable
private fun YearCategoryRow(row: YearCategoryUi) {
    val color = tagColor(row.color)
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .padding(vertical = RowVertical)
            .testTag(TestTags.YEAR_END_CATEGORY_PREFIX + row.name),
        verticalArrangement = Arrangement.spacedBy(BarGap),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(AmountGap)) {
            Text(
                text = row.name,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            AmountText(text = row.projected)
        }
        FillBar(row.projectedFraction, color, Modifier.fillMaxWidth())
        FillBar(
            row.priorFraction,
            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = PRIOR_ALPHA),
            Modifier.fillMaxWidth(),
        )
        HintText(stringResource(R.string.year_end_category_prior, row.prior))
    }
}

@Composable
private fun RemainingCard(year: YearEndUi) {
    val locale = currentLocale()
    InsightCard(title = stringResource(R.string.year_end_remaining_title)) {
        GroupedBarChart(
            groups = year.remaining.map { BarGroup(monthAxisLabel(it.month, locale), it.spent, it.projected) },
            firstLabel = stringResource(R.string.year_end_legend_spent),
            secondLabel = stringResource(R.string.projection_legend_projected),
            description = stringResource(R.string.year_end_remaining_description, year.year),
            chartTestTag = TestTags.YEAR_END_REMAINING,
        )
    }
}
