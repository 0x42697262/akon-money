package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.CategoryComparison
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.GroupTotal
import com.wineff.akonmoney.domain.report.Highlight
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun GroupBy.drillKind(): InsightDrillKind = when (this) {
    GroupBy.Category -> InsightDrillKind.Category
    GroupBy.Tag -> InsightDrillKind.Tag
}

internal fun money(minor: Long, currency: CurrencyFormat): String = formatMoney(minor, currency, FractionMode.Never)

internal fun wholePercent(pct: Double): Int = abs(pct).roundToInt()

internal fun changeOf(baselineMinor: Long?, changePct: Double?): ChangeLabel = when {
    baselineMinor == null -> ChangeLabel.None
    baselineMinor == 0L || changePct == null -> ChangeLabel.New
    else -> percentChange(changePct)
}

internal fun percentChange(changePct: Double): ChangeLabel.Percent = ChangeLabel.Percent(
    text = formatSignedPercent(changePct / InsightsConstants.PERCENT),
    trend =
    when {
        abs(changePct) < InsightsConstants.FLAT_CHANGE_PCT -> Trend.Flat
        changePct > 0 -> Trend.Up
        else -> Trend.Down
    },
)

internal fun daySeed(date: LocalDate): InsightTarget = InsightTarget.History(HistorySeed(from = date, to = date))

internal fun highlightItem(
    highlight: Highlight,
    groupBy: GroupBy,
    window: Window,
    currency: CurrencyFormat,
): HighlightItem = when (highlight) {
    is Highlight.CategoryAbove ->
        HighlightItem.Above(
            highlight.name,
            wholePercent(highlight.changePct),
            window.drill(groupBy.drillKind(), highlight.name),
        )

    is Highlight.CategoryBelow ->
        HighlightItem.Below(
            highlight.name,
            wholePercent(highlight.changePct),
            window.drill(groupBy.drillKind(), highlight.name),
        )

    is Highlight.NewCategory ->
        HighlightItem.New(
            highlight.name,
            money(highlight.totalMinor, currency),
            window.drill(groupBy.drillKind(), highlight.name),
        )

    is Highlight.BiggestDay ->
        HighlightItem.BiggestDay(
            highlight.date,
            money(highlight.totalMinor, currency),
            highlight.count.toInt(),
            daySeed(highlight.date),
        )
}

internal fun comparisonRows(
    categories: List<CategoryComparison>,
    groupBy: GroupBy,
    window: Window,
    currency: CurrencyFormat,
): List<BarRow> {
    val largest = categories.maxOfOrNull { it.totalMinor }?.takeIf { it > 0 } ?: 1L
    return categories.filter { it.totalMinor > 0 }.map { category ->
        BarRow(
            key = category.name,
            label = category.name,
            color = category.color,
            amount = money(category.totalMinor, currency),
            fraction = (category.totalMinor.toDouble() / largest).toFloat(),
            change = changeOf(category.baselineMinor, category.changePct),
            target = window.drill(groupBy.drillKind(), category.name),
        )
    }
}

internal fun twelveMonths(
    year: AnalyticsReport,
    today: LocalDate,
    window: Window,
    currency: CurrencyFormat,
): List<ChartBar> {
    val last = YearMonth.from(today)
    val totals = year.monthly.associate { it.key to it.totalMinor }
    val selected = generateSequence(YearMonth.from(window.from)) { it.plusMonths(1) }
        .takeWhile { !it.isAfter(YearMonth.from(window.to)) }
        .toSet()
    return (InsightsConstants.MONTHS_SHOWN - 1 downTo 0).map { back ->
        val month = last.minusMonths(back)
        val total = totals[month.toString()] ?: 0L
        ChartBar(
            key = month.toString(),
            value = total.toDouble(),
            highlighted = month in selected,
            amount = money(total, currency),
        )
    }
}

internal fun overviewUi(
    overview: Overview,
    report: AnalyticsReport,
    year: AnalyticsReport,
    groupBy: GroupBy,
    window: Window,
    today: LocalDate,
    currency: CurrencyFormat,
): OverviewUi = OverviewUi(
    stats =
    listOf(
        StatTile(StatKind.Spent, money(overview.totalMinor, currency)),
        StatTile(StatKind.Expenses, overview.count.toString()),
        StatTile(StatKind.PerDay, money(overview.perDayMinor, currency)),
        StatTile(
            StatKind.Median,
            report.baseline.medianMinor?.let { money(it, currency) } ?: InsightsConstants.UNKNOWN_VALUE,
        ),
    ),
    highlights = overview.highlights.map { highlightItem(it, groupBy, window, currency) },
    comparisons = comparisonRows(overview.categories, groupBy, window, currency),
    lastTwelveMonths = twelveMonths(year, today, window, currency),
)

internal fun groupRows(
    report: AnalyticsReport,
    groupBy: GroupBy,
    window: Window,
    currency: CurrencyFormat,
): List<GroupRowUi> {
    val totals: List<GroupTotal> = if (groupBy == GroupBy.Category) report.categoryTotals else report.tagTotals
    val largest = totals.maxOfOrNull { it.totalMinor }?.takeIf { it > 0 } ?: 1L
    val consistency = report.consistency.associateBy { it.name }
    val growth = report.growth.associateBy { it.name }
    return totals.map { total ->
        val tagRow = groupBy == GroupBy.Tag
        GroupRowUi(
            key = total.name,
            name = total.name,
            color = total.color,
            total = money(total.totalMinor, currency),
            share = total.pctOfTotal.roundToInt(),
            count = total.count,
            average = money(total.avgPerTxMinor, currency),
            fraction = (total.totalMinor.toDouble() / largest).toFloat(),
            presence = consistency[total.name]?.takeIf { tagRow }?.presencePct?.roundToInt(),
            growth = growth[total.name]?.takeIf { tagRow }?.growthPct?.let(::percentChange) ?: ChangeLabel.None,
            target = window.drill(groupBy.drillKind(), total.name),
        )
    }
}

internal fun trendsUi(
    report: AnalyticsReport,
    year: AnalyticsReport,
    monthlyRange: MonthlyTotalsRange,
    window: Window,
    today: LocalDate,
    currency: CurrencyFormat,
    periodReport: AnalyticsReport = report,
): TrendsUi = TrendsUi(
    months =
    when (monthlyRange) {
        MonthlyTotalsRange.LastTwelveMonths -> twelveMonths(year, today, window, currency)

        MonthlyTotalsRange.SelectedPeriod ->
            periodReport.monthly.mapNotNull { bucket ->
                monthOrNull(bucket.key)?.let {
                    ChartBar(bucket.key, bucket.totalMinor.toDouble(), false, money(bucket.totalMinor, currency))
                }
            }
    },
    daily =
    report.dailyPoints.mapNotNull { point ->
        dateOrNull(point.date)?.let {
            DailyPointUi(
                it,
                point.totalMinor.toDouble(),
                point.avg7Minor.toDouble(),
                point.avg30Minor.toDouble(),
                money(point.totalMinor, currency),
            )
        }
    },
    monthChange = report.monthChange.changePct?.let(::percentChange) ?: ChangeLabel.None,
)

internal fun weekdayOf(name: String): DayOfWeek? =
    DayOfWeek.entries.firstOrNull { it.getDisplayName(TextStyle.FULL, Locale.ENGLISH) == name }

internal fun daysUi(report: AnalyticsReport, window: Window, currency: CurrencyFormat): DaysUi = DaysUi(
    weekdays =
    report.weekdays.mapNotNull { bucket ->
        weekdayOf(bucket.key)?.let { day ->
            ChartBar(day.value.toString(), bucket.totalMinor.toDouble(), false, money(bucket.totalMinor, currency))
        }
    },
    topDays =
    report.topDays.mapNotNull { day ->
        dateOrNull(day.date)?.let { date ->
            ListRowUi(day.date, day.date, day.count.toString(), money(day.totalMinor, currency), daySeed(date))
        }
    },
    topTransactions =
    report.topTransactions.mapNotNull { txn ->
        dateOrNull(txn.date)?.let { date ->
            ListRowUi(txn.id.toString(), txn.category, txn.date, money(txn.amountMinor, currency), daySeed(date))
        }
    },
    tiers =
    report.tiers.filter { it.count > 0 }.map { tier ->
        BarRow(
            key = tier.label,
            label = tier.label,
            color = null,
            amount = money(tier.totalMinor, currency),
            fraction = (tier.pctOfTotal / InsightsConstants.PERCENT).toFloat(),
            change = ChangeLabel.None,
            target = window.drill(InsightDrillKind.Tier, tier.label),
        )
    },
    longestStreak =
    report.streaks.maxByOrNull { it.length }?.let { span(it.length, it.start, it.end) },
    longestGap = report.gaps.maxByOrNull { it.days }?.let { span(it.days, it.from, it.to) },
)

internal fun weekdayLists(expenses: List<Expense>, currency: CurrencyFormat): Pair<List<ListRowUi>, List<ListRowUi>> {
    val days =
        expenses
            .groupBy { it.spentOn }
            .map { (date, rows) -> Triple(date, rows.size, rows.sumOf { it.mainAmountMinor }) }
            .sortedByDescending { it.third }
            .take(InsightsConstants.TOP_ROWS)
            .map { (date, count, minor) ->
                ListRowUi(
                    date.toString(),
                    date.toString(),
                    count.toString(),
                    money(minor, currency),
                    daySeed(date),
                )
            }
    val transactions =
        expenses
            .sortedByDescending { it.mainAmountMinor }
            .take(InsightsConstants.TOP_ROWS)
            .map { expense ->
                ListRowUi(
                    expense.id.toString(),
                    expense.tags.firstOrNull()?.category ?: InsightsConstants.UNCATEGORIZED,
                    expense.spentOn.toString(),
                    money(expense.mainAmountMinor, currency),
                    daySeed(expense.spentOn),
                )
            }
    return days to transactions
}

private fun span(days: Long, from: String, to: String): SpanUi? {
    val start = dateOrNull(from)
    val end = dateOrNull(to)
    return if (start == null || end == null) {
        null
    } else {
        SpanUi(days, start, end, InsightTarget.History(HistorySeed(from = start, to = end)))
    }
}

internal fun dateOrNull(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}

internal fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}
