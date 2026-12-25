package com.wineff.akonmoney.ui.feature.home

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.UnusualDays
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatCompact
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.pow

internal fun Expense.toItem(zone: ZoneId): ExpenseItem = ExpenseItem(
    id = id,
    note = notes,
    tags = tags,
    date = spentOn,
    time = runCatching { OffsetDateTime.parse(spentAt).atZoneSameInstant(zone).toLocalTime() }.getOrNull(),
    amount = formatMoney(mainAmountMinor, mainCurrency.format(), FractionMode.Auto),
    isTransfer = !isSpending,
    ratePending = rateSource == RateOrigin.EcbProvisional,
)

internal fun trendOf(changePct: Double?): Trend = when {
    changePct == null -> Trend.Flat
    changePct > 0 -> Trend.Up
    changePct < 0 -> Trend.Down
    else -> Trend.Flat
}

internal fun paceSummary(pace: MonthPace, currency: Currency): PaceSummary {
    val format = currency.format()
    val previousSameDay = pace.previousSameDayMinor
    val scale = maxOf(pace.projectedTotalMinor, pace.previousTotalMinor ?: 0L, pace.spentMinor)
    val month = YearMonth.parse(pace.month)
    return PaceSummary(
        dayOfMonth = pace.dayOfMonth,
        daysInMonth = pace.daysInMonth,
        spent = whole(pace.spentMinor, format),
        change = pace.changeVsPreviousMinor?.let { whole(abs(it), format) },
        changePercent = pace.changeVsPreviousPct?.let { formatSignedPercent(it / HomeConstants.PERCENT) },
        trend = trendOf(pace.changeVsPreviousPct),
        previousMonth = month.minusMonths(1),
        projected = whole(pace.projectedTotalMinor, format),
        previousTotal = pace.previousTotalMinor?.let { whole(it, format) },
        progress = if (scale > 0) (pace.spentMinor.toDouble() / scale).toFloat() else 0f,
        tick = previousSameDay?.takeIf { scale > 0 }?.let { (it.toDouble() / scale).toFloat() },
    )
}

private fun whole(minor: Long, format: CurrencyFormat): String = formatMoney(minor, format, FractionMode.Never)

internal fun whereItWent(overview: Overview, currency: Currency): WhereItWent {
    val spending = overview.categories.filter { it.totalMinor > 0 }.sortedByDescending { it.totalMinor }
    val total = spending.sumOf { it.totalMinor }
    if (total <= 0) return WhereItWent(emptyList(), 0f)
    val top = spending.take(HomeConstants.WHERE_IT_WENT_SLICES)
    val slices =
        top.map {
            ShareSlice(
                it.name,
                it.color,
                whole(it.totalMinor, currency.format()),
                (it.totalMinor.toDouble() / total).toFloat(),
            )
        }
    return WhereItWent(slices, (1f - slices.sumOf { it.fraction.toDouble() }.toFloat()).coerceAtLeast(0f))
}

internal fun breakdown(overview: Overview, groupBy: GroupBy, biggest: ExpenseItem?, currency: Currency): Breakdown {
    val rows = overview.categories.filter { it.totalMinor > 0 }.sortedByDescending { it.totalMinor }
    val max = rows.maxOfOrNull { it.totalMinor } ?: 0L
    return Breakdown(
        groupBy = groupBy,
        total = whole(overview.totalMinor, currency.format()),
        count = overview.count,
        dayOfMonth = overview.days.toInt(),
        rows =
        rows.map { row ->
            val baseline = row.baselineMinor
            val changePct = row.changePct
            BreakdownRow(
                name = row.name,
                color = row.color,
                amount = whole(row.totalMinor, currency.format()),
                fraction = if (max > 0) (row.totalMinor.toDouble() / max).toFloat() else 0f,
                change =
                when {
                    baseline == null -> BreakdownChange.None
                    baseline == 0L || changePct == null -> BreakdownChange.New
                    else -> BreakdownChange.Percent(percentText(changePct), breakdownTrend(changePct))
                },
            )
        },
        biggest = biggest,
    )
}

private fun breakdownTrend(changePct: Double): Trend =
    if (abs(changePct) < HomeConstants.FLAT_CHANGE_PCT) Trend.Flat else trendOf(changePct)

private fun percentText(changePct: Double): String = formatSignedPercent(changePct / HomeConstants.PERCENT)

internal fun calendarMonth(
    month: YearMonth,
    today: LocalDate,
    expenses: List<Expense>,
    summaries: List<DaySummary>,
    selectedDay: LocalDate?,
    currency: Currency,
    zone: ZoneId,
    preferences: Preferences,
    neighbors: Pair<List<DaySummary>, List<DaySummary>>? = null,
): CalendarMonth {
    val days = monthDays(month, today, summaries, currency, preferences)
    val selected = expenses.filter { it.spentOn == selectedDay }
    val selectedTotal = selected.filter { it.isSpending && !it.pendingRebase }.sumOf { it.mainAmountMinor }
    return CalendarMonth(
        month = month,
        weekStart = preferences.weekStart,
        leadingBlanks = leadingBlanks(month, preferences.weekStart),
        days = days,
        selectedDay = selectedDay,
        selectedExpenses = selected.map { it.toItem(zone) },
        selectedTotal = selectedDay?.let { formatMoney(selectedTotal, currency.format(), FractionMode.Auto) },
        previous = neighbors?.let { monthGrid(month.minusMonths(1), today, it.first, currency, preferences) },
        next = neighbors?.let { monthGrid(month.plusMonths(1), today, it.second, currency, preferences) },
    )
}

private fun monthGrid(
    month: YearMonth,
    today: LocalDate,
    summaries: List<DaySummary>,
    currency: Currency,
    preferences: Preferences,
): MonthGrid = MonthGrid(
    month = month,
    leadingBlanks = leadingBlanks(month, preferences.weekStart),
    days = monthDays(month, today, summaries, currency, preferences),
)

private fun monthDays(
    month: YearMonth,
    today: LocalDate,
    summaries: List<DaySummary>,
    currency: Currency,
    preferences: Preferences,
): List<CalendarDay> {
    val totals = summaries.associate { it.date to it.spentMinor }
    val unusual = UnusualDays.markSummaries(summaries, preferences.unusualDays)
    val divisor = HomeConstants.DECIMAL_BASE.pow(currency.exponent)
    val max = totals.values.maxOrNull()?.coerceAtLeast(0) ?: 0L
    return (1..month.lengthOfMonth()).map { day ->
        val date = month.atDay(day)
        val total = totals[date] ?: 0L
        CalendarDay(
            date = date,
            total = if (total > 0) formatCompact(total / divisor) else null,
            level = if (max > 0) total.toFloat() / max else 0f,
            isHigh = date in unusual,
            isFuture = date.isAfter(today),
            isToday = date == today,
        )
    }
}

internal fun leadingBlanks(month: YearMonth, weekStart: WeekStart): Int {
    val first = month.atDay(1).dayOfWeek
    val start = if (weekStart == WeekStart.Sunday) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
    return (first.value - start.value + HomeConstants.DAYS_PER_WEEK) % HomeConstants.DAYS_PER_WEEK
}

internal fun todayLine(expenses: List<Expense>, today: LocalDate, zone: ZoneId): List<ExpenseItem> =
    expenses.filter { it.spentOn == today }.map { it.toItem(zone) }

internal fun todayTotal(expenses: List<Expense>, today: LocalDate, currency: Currency): String {
    val minor =
        expenses.filter { it.spentOn == today && it.isSpending && !it.pendingRebase }.sumOf { it.mainAmountMinor }
    return formatMoney(minor, currency.format(), FractionMode.Auto)
}
