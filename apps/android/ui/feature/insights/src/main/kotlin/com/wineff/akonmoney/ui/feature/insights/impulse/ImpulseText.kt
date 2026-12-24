package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.DayOfWeek
import java.time.YearMonth
import java.time.format.TextStyle

@Composable
fun impulseSummaryText(summary: ImpulseSummary): String = when (summary) {
    ImpulseSummary.Loading -> stringResource(R.string.impulse_entry_loading)

    ImpulseSummary.NoSpending -> stringResource(R.string.impulse_entry_empty)

    is ImpulseSummary.Ready ->
        if (summary.thisMonth) {
            stringResource(R.string.impulse_entry_this_month, summary.rate)
        } else {
            stringResource(R.string.impulse_entry_month, summary.rate, monthName(summary.month))
        }

    is ImpulseSummary.Failed -> errorMessage(summary.code)
}

@Composable
internal fun monthName(month: YearMonth): String = month.month.getDisplayName(TextStyle.FULL, currentLocale())

@Composable
internal fun dayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, currentLocale())

@Composable
internal fun dayShort(day: DayOfWeek): String = day.getDisplayName(TextStyle.SHORT, currentLocale())

@StringRes
private fun partTitle(part: ImpulseDayPart): Int = when (part) {
    ImpulseDayPart.Night -> R.string.impulse_part_night
    ImpulseDayPart.Morning -> R.string.impulse_part_morning
    ImpulseDayPart.Afternoon -> R.string.impulse_part_afternoon
    ImpulseDayPart.Evening -> R.string.impulse_part_evening
}

@StringRes
private fun partLower(part: ImpulseDayPart): Int = when (part) {
    ImpulseDayPart.Night -> R.string.impulse_part_night_lower
    ImpulseDayPart.Morning -> R.string.impulse_part_morning_lower
    ImpulseDayPart.Afternoon -> R.string.impulse_part_afternoon_lower
    ImpulseDayPart.Evening -> R.string.impulse_part_evening_lower
}

@Composable
internal fun partName(part: ImpulseDayPart): String = stringResource(partTitle(part))

@StringRes
private fun partShort(part: ImpulseDayPart): Int = when (part) {
    ImpulseDayPart.Night -> R.string.impulse_part_night_short
    ImpulseDayPart.Morning -> R.string.impulse_part_morning_short
    ImpulseDayPart.Afternoon -> R.string.impulse_part_afternoon_short
    ImpulseDayPart.Evening -> R.string.impulse_part_evening_short
}

@Composable
internal fun partShortName(part: ImpulseDayPart): String = stringResource(partShort(part))

@Composable
internal fun dayPartsLine(parts: List<DayPartUi>): String = joinUnbroken(
    parts.map { stringResource(R.string.impulse_heat_part_range, partName(it.part), it.startHour, it.endHour) },
)

@Composable
internal fun cellInfo(cell: HeatCellUi): String = pluralStringResource(
    R.plurals.impulse_heat_info,
    cell.count,
    dayName(cell.day),
    stringResource(partLower(cell.part)),
    cell.count,
    cell.total,
)

@Composable
internal fun cellDescription(cell: HeatCellUi): String = stringResource(
    R.string.impulse_heat_cell_description,
    dayName(cell.day),
    stringResource(partLower(cell.part)),
    cell.count,
)

@Composable
internal fun weekdayValue(day: WeekdayUi): String = stringResource(R.string.impulse_weekday_value, day.count, day.total)

@Composable
internal fun monthInfo(bar: MonthBarUi): String = pluralStringResource(
    R.plurals.impulse_month_info,
    bar.purchases,
    monthName(bar.month),
    bar.rate,
    bar.small,
    bar.purchases,
    bar.total,
)

@Composable
internal fun periodPhrase(range: InsightsRange): String = stringResource(
    when (range) {
        InsightsRange.All -> R.string.impulse_period_all
        InsightsRange.ThisMonth -> R.string.impulse_period_this_month
        InsightsRange.LastMonth -> R.string.impulse_period_last_month
        InsightsRange.ThreeMonths -> R.string.impulse_period_three_months
        InsightsRange.TwelveMonths -> R.string.impulse_period_twelve_months
        InsightsRange.Custom -> R.string.impulse_period_custom
    },
)

@Composable
internal fun trendPillText(headline: HeadlineUi): String = when (headline.trend) {
    ImpulseTrend.Up -> pluralStringResource(R.plurals.impulse_pill_up, headline.points, headline.points)
    ImpulseTrend.Down -> pluralStringResource(R.plurals.impulse_pill_down, headline.points, headline.points)
    ImpulseTrend.Flat -> stringResource(R.string.impulse_pill_flat)
    ImpulseTrend.NoEarlier -> stringResource(R.string.impulse_pill_none)
}

@Composable
internal fun versusText(headline: HeadlineUi): String {
    val previous = monthName(headline.month.minusMonths(1))
    val rate = headline.previousRate.orEmpty()
    val versus =
        when (headline.trend) {
            ImpulseTrend.Up -> stringResource(versus(headline, VersusKind.Up), rate, previous)
            ImpulseTrend.Down -> stringResource(versus(headline, VersusKind.Down), rate, previous)
            ImpulseTrend.Flat -> stringResource(versus(headline, VersusKind.Flat), previous, rate)
            ImpulseTrend.NoEarlier -> stringResource(R.string.impulse_vs_none, previous)
        }
    val mostly =
        when (headline.mostly.size) {
            0 -> null
            1 -> stringResource(R.string.impulse_mostly_one, headline.mostly.first())
            else -> stringResource(R.string.impulse_mostly_two, headline.mostly[0], headline.mostly[1])
        }
    return listOfNotNull(versus, mostly).joinToString(ImpulseConstants.SENTENCE_SEPARATOR)
}

private enum class VersusKind { Up, Down, Flat }

@StringRes
private fun versus(headline: HeadlineUi, kind: VersusKind): Int = if (headline.previousWhole) {
    when (kind) {
        VersusKind.Up -> R.string.impulse_vs_up_whole
        VersusKind.Down -> R.string.impulse_vs_down_whole
        VersusKind.Flat -> R.string.impulse_vs_flat_whole
    }
} else {
    when (kind) {
        VersusKind.Up -> R.string.impulse_vs_up
        VersusKind.Down -> R.string.impulse_vs_down
        VersusKind.Flat -> R.string.impulse_vs_flat
    }
}

@Composable
internal fun howText(headline: HeadlineUi): String {
    val how = stringResource(if (headline.custom) R.string.impulse_how_custom else R.string.impulse_how_auto)
    return pluralStringResource(R.plurals.impulse_how, headline.tagCount, how, headline.tagCount)
}
