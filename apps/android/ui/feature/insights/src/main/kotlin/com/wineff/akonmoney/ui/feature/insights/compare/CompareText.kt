package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.YearMonth

@Composable
fun compareSummaryText(summary: CompareSummary): String = when (summary) {
    CompareSummary.Empty -> stringResource(R.string.compare_entry_empty)
    is CompareSummary.Ready -> summary.names.joinToString(stringResource(R.string.compare_entry_separator))
    is CompareSummary.Failed -> errorMessage(summary.code)
}

@Composable
internal fun compareMonthTitle(month: YearMonth): String =
    DateFormats.format(month, DateSkeleton.ShortMonthYear, currentLocale())
