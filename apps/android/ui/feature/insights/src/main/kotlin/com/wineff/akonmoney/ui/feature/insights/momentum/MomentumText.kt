package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.InsightsConstants
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.LocalDate

@Composable
fun momentumSummaryText(summary: MomentumSummary): String = when (summary) {
    MomentumSummary.Loading -> stringResource(R.string.momentum_entry_loading)
    MomentumSummary.NoSpending -> stringResource(R.string.momentum_entry_empty)
    MomentumSummary.NoBigPurchases -> stringResource(R.string.momentum_entry_no_big)
    is MomentumSummary.NeedsMore -> stringResource(R.string.momentum_entry_needs_more, summary.needed, summary.counted)
    is MomentumSummary.Ready -> stringResource(R.string.momentum_entry_ready, summary.ratio)
    is MomentumSummary.Failed -> errorMessage(summary.code)
}

@StringRes
internal fun verdictPill(verdict: MomentumVerdict): Int = when (verdict) {
    MomentumVerdict.Busier -> R.string.momentum_pill_busier
    MomentumVerdict.Quieter -> R.string.momentum_pill_quieter
    MomentumVerdict.Same -> R.string.momentum_pill_same
    MomentumVerdict.NotEnough -> R.string.momentum_pill_not_enough
}

@StringRes
internal fun verdictHeadline(verdict: MomentumVerdict): Int = when (verdict) {
    MomentumVerdict.Busier -> R.string.momentum_headline_busier
    MomentumVerdict.Quieter -> R.string.momentum_headline_quieter
    MomentumVerdict.Same -> R.string.momentum_headline_same
    MomentumVerdict.NotEnough -> R.string.momentum_headline_not_enough
}

@Composable
internal fun periodPhrase(range: InsightsRange): String = stringResource(
    when (range) {
        InsightsRange.All -> R.string.momentum_period_all
        InsightsRange.ThisMonth -> R.string.momentum_period_this_month
        InsightsRange.LastMonth -> R.string.momentum_period_last_month
        InsightsRange.ThreeMonths -> R.string.momentum_period_three_months
        InsightsRange.TwelveMonths -> R.string.momentum_period_twelve_months
        InsightsRange.Custom -> R.string.momentum_period_custom
    },
)

@Composable
internal fun basedOnText(verdict: VerdictUi): String {
    val change =
        when (verdict.direction) {
            ChangeDirection.More -> stringResource(R.string.momentum_change_more, verdict.change)
            ChangeDirection.Less -> stringResource(R.string.momentum_change_less, verdict.change)
            ChangeDirection.Same -> stringResource(R.string.momentum_change_same)
        }
    return pluralStringResource(
        R.plurals.momentum_based_on,
        verdict.counted,
        verdict.counted,
        verdict.normalWeek,
        change,
    )
}

@Composable
internal fun howText(verdict: VerdictUi): String {
    val how = stringResource(if (verdict.custom) R.string.momentum_how_custom else R.string.momentum_how_auto)
    val leftOut = verdict.leftOut
    val text =
        when {
            leftOut.isEmpty() -> how

            leftOut.size <= MomentumConstants.NAMED_LEFT_OUT ->
                stringResource(
                    R.string.momentum_how_left_out,
                    how,
                    leftOut.joinToString(InsightsConstants.LIST_SEPARATOR),
                )

            else ->
                stringResource(
                    R.string.momentum_how_left_out,
                    how,
                    pluralStringResource(R.plurals.momentum_tag_count, leftOut.size, leftOut.size),
                )
        }
    return stringResource(R.string.momentum_line_how, text)
}

@Composable
internal fun ratioPillText(ratio: String, tone: RatioTone): String = stringResource(
    when (tone) {
        RatioTone.Warm -> R.string.momentum_pill_up
        RatioTone.Cool -> R.string.momentum_pill_down
        RatioTone.Neutral -> R.string.momentum_pill_even
    },
    ratio,
)

@Composable
internal fun countingPillText(purchase: PurchaseUi): String =
    stringResource(R.string.momentum_still_counting_pill, purchase.daysElapsed, purchase.windowDays)

@Composable
internal fun shortDate(date: LocalDate, today: LocalDate?): String {
    val skeleton = if (date.year == (today ?: date).year) DateSkeleton.Day else DateSkeleton.DayYear
    return DateFormats.format(date, skeleton, currentLocale())
}

@Composable
internal fun longDate(date: LocalDate): String = DateFormats.format(date, DateSkeleton.WeekdayDayYear, currentLocale())

@Composable
internal fun purchaseMeta(purchase: PurchaseUi, today: LocalDate?): String {
    val date = shortDate(purchase.date, today)
    return when (purchase.others.size) {
        0 -> date
        1 -> stringResource(R.string.momentum_row_other, date)
        else -> stringResource(R.string.momentum_row_others, date, purchase.others.size)
    }
}

@Composable
internal fun binLabel(bin: BinUi): String {
    val min = bin.min
    val max = bin.max
    return when {
        min == null -> stringResource(R.string.momentum_bin_under, max.orEmpty())
        max == null -> stringResource(R.string.momentum_bin_over, min)
        else -> stringResource(R.string.momentum_bin_range, min, max)
    }
}
