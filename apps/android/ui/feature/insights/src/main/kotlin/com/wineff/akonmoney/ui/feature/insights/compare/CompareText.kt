package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import com.wineff.akonmoney.ui.feature.insights.title
import java.time.YearMonth
import java.time.format.DateTimeFormatter

@Composable
fun compareSummaryText(summary: CompareSummary): String = when (summary) {
    CompareSummary.Empty -> stringResource(R.string.compare_entry_empty)
    is CompareSummary.Ready -> summary.names.joinToString(stringResource(R.string.compare_entry_separator))
}

@Composable
internal fun periodChipLabel(state: CompareState): String {
    val from = state.from
    val to = state.to
    if (state.period.range != InsightsRange.Custom || from == null || to == null) {
        return stringResource(state.period.range.title())
    }
    val pattern = if (from.year == to.year) CompareConstants.DATE_PATTERN else CompareConstants.DATE_YEAR_PATTERN
    val format = DateTimeFormatter.ofPattern(pattern, currentLocale())
    return stringResource(R.string.insights_period_span, from.format(format), to.format(format))
}

@Composable
internal fun compareMonthTitle(month: YearMonth): String =
    month.format(DateTimeFormatter.ofPattern(CompareConstants.MONTH_YEAR_PATTERN, currentLocale()))
