package com.wineff.akonmoney.ui.feature.home

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatCompact
import com.wineff.akonmoney.ui.core.format.formatMajor
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.pow

internal fun Expense.isSpending(): Boolean = tags.none { it.isTransfer }

internal fun Expense.toItem(zone: ZoneId): ExpenseItem = ExpenseItem(
    id = id,
    note = notes,
    tags = tags,
    date = spentOn,
    time = runCatching { OffsetDateTime.parse(spentAt).atZoneSameInstant(zone).toLocalTime() }.getOrNull(),
    amount = formatMoney(mainAmountMinor, mainCurrency.format(), FractionMode.Auto),
    isTransfer = !isSpending(),
)

internal fun trendOf(changePct: Double?): Trend = when {
    changePct == null -> Trend.Flat
    changePct > 0 -> Trend.Up
    changePct < 0 -> Trend.Down
    else -> Trend.Flat
}

internal fun paceSummary(pace: MonthPace, currency: Currency): PaceSummary {
    val format = currency.format()
    val previousSameDay = pace.previousSameDay
    val difference = previousSameDay?.let { pace.spent - it }
    val scale = maxOf(pace.projectedTotal, pace.previousTotal ?: 0.0, pace.spent)
    val month = YearMonth.parse(pace.month)
    return PaceSummary(
        dayOfMonth = pace.dayOfMonth,
        daysInMonth = pace.daysInMonth,
        spent = formatMajor(pace.spent, format),
        change = difference?.let { formatMajor(abs(it), format) },
        changePercent = pace.changeVsPreviousPct?.let { formatSignedPercent(it / HomeConstants.PERCENT) },
        trend = trendOf(pace.changeVsPreviousPct),
        previousMonth = month.minusMonths(1),
        projected = formatMajor(pace.projectedTotal, format),
        previousTotal = pace.previousTotal?.let { formatMajor(it, format) },
        progress = if (scale > 0) (pace.spent / scale).toFloat() else 0f,
        tick = previousSameDay?.takeIf { scale > 0 }?.let { (it / scale).toFloat() },
    )
}

internal fun whereItWent(overview: Overview, currency: Currency): WhereItWent {
    val spending = overview.categories.filter { it.total > 0 }.sortedByDescending { it.total }
    val total = spending.sumOf { it.total }
    if (total <= 0) return WhereItWent(emptyList(), 0f)
    val top = spending.take(HomeConstants.WHERE_IT_WENT_SLICES)
    val slices =
        top.map {
            ShareSlice(it.name, it.color, formatMajor(it.total, currency.format()), (it.total / total).toFloat())
        }
    return WhereItWent(slices, (1f - slices.sumOf { it.fraction.toDouble() }.toFloat()).coerceAtLeast(0f))
}

internal fun breakdown(overview: Overview, groupBy: GroupBy, biggest: ExpenseItem?, currency: Currency): Breakdown {
    val rows = overview.categories.filter { it.total > 0 }.sortedByDescending { it.total }
    val max = rows.maxOfOrNull { it.total } ?: 0.0
    return Breakdown(
        groupBy = groupBy,
        total = formatMajor(overview.total, currency.format()),
        count = overview.count,
        dayOfMonth = overview.days.toInt(),
        rows =
        rows.map { row ->
            val baseline = row.baseline
            val changePct = row.changePct
            BreakdownRow(
                name = row.name,
                color = row.color,
                amount = formatMajor(row.total, currency.format()),
                fraction = if (max > 0) (row.total / max).toFloat() else 0f,
                change =
                when {
                    baseline == null -> BreakdownChange.None
                    baseline == 0.0 || changePct == null -> BreakdownChange.New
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

internal fun dayTotals(expenses: List<Expense>): Map<LocalDate, Long> = expenses
    .filter { it.isSpending() }
    .groupBy { it.spentOn }
    .mapValues { (_, list) -> list.sumOf { it.mainAmountMinor } }

internal fun calendarMonth(
    month: YearMonth,
    today: LocalDate,
    expenses: List<Expense>,
    selectedDay: LocalDate?,
    currency: Currency,
    zone: ZoneId,
): CalendarMonth {
    val totals = dayTotals(expenses)
    val divisor = HomeConstants.DECIMAL_BASE.pow(currency.exponent)
    val nonZero = totals.values.filter { it > 0 }.sorted()
    val max = nonZero.maxOrNull() ?: 0L
    val typical = median(nonZero)
    val days =
        (1..month.lengthOfMonth()).map { day ->
            val date = month.atDay(day)
            val total = totals[date] ?: 0L
            CalendarDay(
                date = date,
                total = if (total > 0) formatCompact(total / divisor) else null,
                level = if (max > 0) total.toFloat() / max else 0f,
                isHigh = typical > 0 && total >= typical * HomeConstants.HIGH_DAY_FACTOR,
                isFuture = date.isAfter(today),
                isToday = date == today,
            )
        }
    val selected = expenses.filter { it.spentOn == selectedDay }
    val selectedTotal = selected.filter { it.isSpending() }.sumOf { it.mainAmountMinor }
    return CalendarMonth(
        month = month,
        leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
        days = days,
        selectedDay = selectedDay,
        selectedExpenses = selected.map { it.toItem(zone) },
        selectedTotal = selectedDay?.let { formatMoney(selectedTotal, currency.format(), FractionMode.Auto) },
    )
}

private fun median(sorted: List<Long>): Double = when {
    sorted.isEmpty() -> 0.0

    sorted.size % HomeConstants.MEDIAN_HALF == 1 -> sorted[sorted.size / HomeConstants.MEDIAN_HALF].toDouble()

    else -> {
        val upper = sorted.size / HomeConstants.MEDIAN_HALF
        (sorted[upper - 1] + sorted[upper]) / HomeConstants.MEDIAN_HALF.toDouble()
    }
}

internal fun todayLine(expenses: List<Expense>, today: LocalDate, zone: ZoneId): List<ExpenseItem> =
    expenses.filter { it.spentOn == today }.map { it.toItem(zone) }

internal fun todayTotal(expenses: List<Expense>, today: LocalDate, currency: Currency): String {
    val minor = expenses.filter { it.spentOn == today && it.isSpending() }.sumOf { it.mainAmountMinor }
    return formatMoney(minor, currency.format(), FractionMode.Auto)
}
