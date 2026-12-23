package com.wineff.akonmoney.ui.feature.insights.projection

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.YearMonth

@Composable
internal fun projectionMonthLabel(month: YearMonth): String =
    DateFormats.format(month, DateSkeleton.ShortMonthYear, currentLocale())

@Composable
internal fun methodLabel(method: ProjectionMethod): String = stringResource(
    when (method) {
        ProjectionMethod.Weighted -> R.string.projection_method_weighted
        ProjectionMethod.Trailing -> R.string.projection_method_trailing
        ProjectionMethod.Linear -> R.string.projection_method_linear
    },
)

@Composable
internal fun tabLabel(tab: ProjectionTab): String = stringResource(
    when (tab) {
        ProjectionTab.Projection -> R.string.projection_tab_next_month
        ProjectionTab.YearEnd -> R.string.projection_tab_year_end
    },
)

@Composable
internal fun trafficLabel(traffic: TrafficLight, hasPrior: Boolean): String = stringResource(
    when {
        !hasPrior -> R.string.year_end_traffic_none
        traffic == TrafficLight.Green -> R.string.year_end_traffic_green
        traffic == TrafficLight.Amber -> R.string.year_end_traffic_amber
        else -> R.string.year_end_traffic_red
    },
)

@Composable
internal fun trafficColor(traffic: TrafficLight): Color = when (traffic) {
    TrafficLight.Green -> MaterialTheme.akonColors.good
    TrafficLight.Amber -> MaterialTheme.akonColors.warn
    TrafficLight.Red -> MaterialTheme.colorScheme.error
}

@Composable
fun projectionSummaryText(summary: ProjectionSummary): String = when (summary) {
    ProjectionSummary.Empty -> stringResource(R.string.projection_entry_empty)

    is ProjectionSummary.Ready -> {
        val year = summary.year
        val annual = summary.annual
        if (year != null && annual != null) {
            stringResource(R.string.projection_entry_year, summary.low, summary.high, year, annual)
        } else {
            stringResource(R.string.projection_entry, summary.low, summary.high)
        }
    }

    is ProjectionSummary.Failed -> errorMessage(summary.code)
}
