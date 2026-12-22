package com.wineff.akonmoney.ui.feature.insights.inflation

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.YearMonth

@Composable
internal fun monthLabel(month: YearMonth): String =
    month.format(DateFormats.formatter(DateSkeleton.ShortMonthYear, currentLocale()))

@Composable
internal fun tierLabel(tier: InflationTier): String = stringResource(
    when (tier) {
        InflationTier.Excellent -> R.string.inflation_tier_excellent
        InflationTier.Good -> R.string.inflation_tier_good
        InflationTier.Moderate -> R.string.inflation_tier_moderate
        InflationTier.HighCreep -> R.string.inflation_tier_high_creep
        InflationTier.Overshoot -> R.string.inflation_tier_overshoot
    },
)

@Composable
internal fun tierColor(tier: InflationTier): Color = when (tier) {
    InflationTier.Excellent, InflationTier.Good -> MaterialTheme.akonColors.good
    InflationTier.Moderate -> MaterialTheme.colorScheme.primary
    InflationTier.HighCreep -> MaterialTheme.akonColors.warn
    InflationTier.Overshoot -> MaterialTheme.colorScheme.error
}

@Composable
internal fun spendingText(change: SpendingChange): String = when (change.trend) {
    SpendingTrend.Up -> stringResource(R.string.inflation_spending_up, change.percent)
    SpendingTrend.Down -> stringResource(R.string.inflation_spending_down, change.percent)
    SpendingTrend.Flat -> stringResource(R.string.inflation_spending_flat)
}

@Composable
internal fun sinceText(change: IncomeChange, month: YearMonth): String = stringResource(
    when (change) {
        IncomeChange.Raise -> R.string.inflation_since_raise
        IncomeChange.PayCut -> R.string.inflation_since_pay_cut
        IncomeChange.Unchanged -> R.string.inflation_since_change
    },
    monthLabel(month),
)

@Composable
internal fun markerText(change: IncomeChange): String = stringResource(
    when (change) {
        IncomeChange.Raise -> R.string.inflation_marker_raise
        IncomeChange.PayCut -> R.string.inflation_marker_pay_cut
        IncomeChange.Unchanged -> R.string.inflation_marker_change
    },
)

@Composable
internal fun headlineText(headline: InflationHeadline): String = when (headline) {
    is InflationHeadline.ShareOfRaise -> stringResource(R.string.inflation_share, headline.percent)

    is InflationHeadline.SpendingFell -> stringResource(R.string.inflation_spending_fell, headline.saved)

    is InflationHeadline.IncomeDown ->
        stringResource(R.string.inflation_income_down, headline.percent, spendingText(headline.spending))

    is InflationHeadline.IncomeFlat -> stringResource(R.string.inflation_income_flat, spendingText(headline.spending))
}

@Composable
internal fun headlineDetail(headline: InflationHeadline): String? = when (headline) {
    is InflationHeadline.ShareOfRaise ->
        stringResource(R.string.inflation_share_detail, headline.extra, headline.raise)

    is InflationHeadline.SpendingFell -> stringResource(R.string.inflation_spending_fell_detail, headline.raise)

    is InflationHeadline.IncomeDown, is InflationHeadline.IncomeFlat -> null
}

@Composable
fun inflationSummaryText(summary: InflationSummary): String = when (summary) {
    InflationSummary.NeedsIncome -> stringResource(R.string.inflation_entry_needs_income)

    InflationSummary.NotEnoughData -> stringResource(R.string.inflation_entry_not_enough)

    is InflationSummary.Ready -> {
        val tier = tierLabel(summary.tier)
        when (val headline = summary.headline) {
            is InflationHeadline.ShareOfRaise -> stringResource(R.string.inflation_entry_share, tier, headline.percent)

            is InflationHeadline.SpendingFell -> stringResource(R.string.inflation_entry_fell, tier)

            is InflationHeadline.IncomeDown, is InflationHeadline.IncomeFlat ->
                stringResource(R.string.inflation_entry_tier, tier, headlineText(headline))
        }
    }
}
