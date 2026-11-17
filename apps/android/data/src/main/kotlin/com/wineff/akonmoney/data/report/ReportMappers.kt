package com.wineff.akonmoney.data.report

import com.wineff.akonmoney.data.core.parseDateOrNull
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.Baseline
import com.wineff.akonmoney.domain.report.Bucket
import com.wineff.akonmoney.domain.report.CategoryComparison
import com.wineff.akonmoney.domain.report.CategorySeries
import com.wineff.akonmoney.domain.report.Consistency
import com.wineff.akonmoney.domain.report.DailyPoint
import com.wineff.akonmoney.domain.report.DayTotal
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.DrillTag
import com.wineff.akonmoney.domain.report.Gap
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.GroupTotal
import com.wineff.akonmoney.domain.report.Growth
import com.wineff.akonmoney.domain.report.Highlight
import com.wineff.akonmoney.domain.report.MonthChange
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.MonthValue
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.StackedMonthly
import com.wineff.akonmoney.domain.report.Streak
import com.wineff.akonmoney.domain.report.TierBucket
import com.wineff.akonmoney.domain.report.TopTransaction
import com.wineff.akonmoney.ffi.AnalyticsReportOut
import com.wineff.akonmoney.ffi.BaselineOut
import com.wineff.akonmoney.ffi.BucketOut
import com.wineff.akonmoney.ffi.CategoryComparisonOut
import com.wineff.akonmoney.ffi.CategorySeriesOut
import com.wineff.akonmoney.ffi.CategoryTotalOut
import com.wineff.akonmoney.ffi.DrillDownOut
import com.wineff.akonmoney.ffi.DrillFilterInput
import com.wineff.akonmoney.ffi.GroupByInput
import com.wineff.akonmoney.ffi.HighlightOut
import com.wineff.akonmoney.ffi.MonthPaceOut
import com.wineff.akonmoney.ffi.OverviewOut
import com.wineff.akonmoney.ffi.StackedMonthlyOut
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

internal fun MonthPaceOut.toDomain(): MonthPace = MonthPace(
    month = month,
    dayOfMonth = dayOfMonth.toInt(),
    daysInMonth = daysInMonth.toInt(),
    spent = spent,
    previousSameDay = previousSameDay,
    previousTotal = previousTotal,
    changeVsPreviousPct = changeVsPreviousPct,
    projectedTotal = projectedTotal,
)

private fun CategoryComparisonOut.toDomain(): CategoryComparison =
    CategoryComparison(name, color, total, sharePct, baseline, changePct)

private fun HighlightOut.toDomain(): Highlight = when (this) {
    is HighlightOut.CategoryAbove -> Highlight.CategoryAbove(name, changePct, total)
    is HighlightOut.CategoryBelow -> Highlight.CategoryBelow(name, changePct, total)
    is HighlightOut.NewCategory -> Highlight.NewCategory(name, total)
    is HighlightOut.BiggestDay -> Highlight.BiggestDay(parseDateOrNull(date) ?: LocalDate.MIN, total, count)
}

internal fun OverviewOut.toDomain(): Overview = Overview(
    from = parseDateOrNull(from) ?: LocalDate.MIN,
    to = parseDateOrNull(to) ?: LocalDate.MIN,
    days = days,
    total = total,
    count = count,
    categories = categories.map { it.toDomain() },
    highlights = highlights.map { it.toDomain() },
)

internal fun CategorySeriesOut.toDomain(): CategorySeries =
    CategorySeries(months, values, total, txnCount, presencePct, cvAllMonths, monthlyAvgActive)

private fun BaselineOut.toDomain(): Baseline = Baseline(
    totalOutflows = totalOutflows,
    trueSpending = trueSpending,
    numTransactions = numTransactions,
    dateRangeDays = dateRangeDays,
    activeSpendingDays = activeSpendingDays,
    avgPerTransaction = avgPerTransaction,
    avgPerActiveDay = avgPerActiveDay,
    avgDailyOverRange = avgDailyOverRange,
    median = median,
)

private fun BucketOut.toDomain(): Bucket = Bucket(key, total, count, activeDays, avgPerTx, avgPerDay)

private fun CategoryTotalOut.toDomain(): GroupTotal = GroupTotal(name, total, count, pctOfTotal, avgPerTx, color)

private fun StackedMonthlyOut.toDomain(): StackedMonthly = StackedMonthly(months, series, colorOf, matrix)

internal fun AnalyticsReportOut.toDomain(): AnalyticsReport = AnalyticsReport(
    baseline = baseline.toDomain(),
    monthly = monthly.map { it.toDomain() },
    weekdays = dayOfWeek.map { it.toDomain() },
    monthChange = MonthChange(monthChange.absChange, monthChange.changePct),
    categoryTotals = superCategories.map { it.toDomain() },
    tagTotals = categories.map { it.toDomain() },
    stackedByCategory = stacked.toDomain(),
    stackedByTag = stackedTags.toDomain(),
    tiers = tiers.map { TierBucket(it.label, it.total, it.count, it.pctOfTotal) },
    streaks = streaks.map { Streak(it.length, it.start, it.end) },
    gaps = gaps.map { Gap(it.days, it.from, it.to) },
    topDays = topDays.map { DayTotal(it.date, it.total, it.count) },
    topTransactions = topTransactions.map { TopTransaction(it.id, it.date, it.amount, it.category, it.color) },
    dailyPoints = dailyPoints.map { DailyPoint(it.date, it.total, it.avg7, it.avg30) },
    monthCount = monthCount,
    hasEnoughHistory = hasEnoughHistory,
    consistency =
    consistency.map {
        Consistency(it.name, it.presencePct, it.monthlyAvgAll, it.monthlyAvgActive, it.cvAllMonths, it.total, it.color)
    },
    growth =
    growth.map {
        Growth(it.name, it.firstHalfAvg, it.secondHalfAvg, it.growthPct, it.slopePerMonth, it.total, it.color)
    },
)

internal fun DrillFilter.toInput(): DrillFilterInput = when (this) {
    is DrillFilter.Group -> DrillFilterInput.Group(groupBy.toInput(), name)
    is DrillFilter.Weekday -> DrillFilterInput.Weekday(day.value)
    is DrillFilter.Month -> DrillFilterInput.Month(month.toString())
    is DrillFilter.Tier -> DrillFilterInput.Tier(label)
}

internal fun GroupBy.toInput(): GroupByInput = when (this) {
    GroupBy.Category -> GroupByInput.CATEGORY
    GroupBy.Tag -> GroupByInput.TAG
}

internal fun DrillDownOut.toDomain(fallback: LocalDate, expenses: List<Expense>): DrillDown = DrillDown(
    from = parseDateOrNull(from) ?: fallback,
    to = parseDateOrNull(to) ?: fallback,
    total = total,
    count = count,
    avgPerTx = avgPerTx,
    sharePct = sharePct,
    baseline = baseline,
    changePct = changePct,
    months = months.mapNotNull { value -> monthOrNull(value.month)?.let { MonthValue(it, value.total) } },
    tags = tags.map { DrillTag(it.id, it.name, it.color, it.total, it.count) },
    expenses = expenses,
)

private fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}
