package com.wineff.akonmoney.data.report

import com.wineff.akonmoney.data.core.storeDate
import com.wineff.akonmoney.data.core.storeMonth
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

internal fun MonthPaceOut.toDomain(): MonthPace = MonthPace(
    month = month,
    dayOfMonth = dayOfMonth.toInt(),
    daysInMonth = daysInMonth.toInt(),
    spentMinor = spentMinor,
    previousSameDayMinor = previousSameDayMinor,
    previousTotalMinor = previousTotalMinor,
    changeVsPreviousMinor = changeVsPreviousMinor,
    changeVsPreviousPct = changeVsPreviousPct,
    projectedTotalMinor = projectedTotalMinor,
)

private fun CategoryComparisonOut.toDomain(): CategoryComparison =
    CategoryComparison(name, color, totalMinor, sharePct, baselineMinor, changePct)

private fun HighlightOut.toDomain(): Highlight = when (this) {
    is HighlightOut.CategoryAbove -> Highlight.CategoryAbove(name, changePct, totalMinor)
    is HighlightOut.CategoryBelow -> Highlight.CategoryBelow(name, changePct, totalMinor)
    is HighlightOut.NewCategory -> Highlight.NewCategory(name, totalMinor)
    is HighlightOut.BiggestDay -> Highlight.BiggestDay(storeDate(date), totalMinor, count)
}

internal fun OverviewOut.toDomain(): Overview = Overview(
    from = storeDate(from),
    to = storeDate(to),
    days = days,
    totalMinor = totalMinor,
    perDayMinor = perDayMinor,
    count = count,
    categories = categories.map { it.toDomain() },
    highlights = highlights.map { it.toDomain() },
)

internal fun CategorySeriesOut.toDomain(): CategorySeries =
    CategorySeries(months, valuesMinor, totalMinor, txnCount, presencePct, cvAllMonths, monthlyAvgActiveMinor)

private fun BaselineOut.toDomain(): Baseline = Baseline(
    totalOutflowsMinor = totalOutflowsMinor,
    trueSpendingMinor = trueSpendingMinor,
    numTransactions = numTransactions,
    dateRangeDays = dateRangeDays,
    activeSpendingDays = activeSpendingDays,
    avgPerTransactionMinor = avgPerTransactionMinor,
    avgPerActiveDayMinor = avgPerActiveDayMinor,
    avgDailyOverRangeMinor = avgDailyOverRangeMinor,
    medianMinor = medianMinor,
)

private fun BucketOut.toDomain(): Bucket = Bucket(key, totalMinor, count, activeDays, avgPerTxMinor, avgPerDayMinor)

private fun CategoryTotalOut.toDomain(): GroupTotal =
    GroupTotal(name, totalMinor, count, pctOfTotal, avgPerTxMinor, color)

private fun StackedMonthlyOut.toDomain(): StackedMonthly = StackedMonthly(months, series, colorOf, matrixMinor)

internal fun AnalyticsReportOut.toDomain(): AnalyticsReport = AnalyticsReport(
    baseline = baseline.toDomain(),
    monthly = monthly.map { it.toDomain() },
    weekdays = dayOfWeek.map { it.toDomain() },
    monthChange = MonthChange(monthChange.absChangeMinor, monthChange.changePct),
    categoryTotals = superCategories.map { it.toDomain() },
    tagTotals = categories.map { it.toDomain() },
    stackedByCategory = stacked.toDomain(),
    stackedByTag = stackedTags.toDomain(),
    tiers = tiers.map { TierBucket(it.label, it.totalMinor, it.count, it.pctOfTotal) },
    streaks = streaks.map { Streak(it.length, it.start, it.end) },
    gaps = gaps.map { Gap(it.days, it.from, it.to) },
    topDays = topDays.map { DayTotal(it.date, it.totalMinor, it.count) },
    topTransactions = topTransactions.map { TopTransaction(it.id, it.date, it.amountMinor, it.category, it.color) },
    dailyPoints = dailyPoints.map { DailyPoint(it.date, it.totalMinor, it.avg7Minor, it.avg30Minor) },
    monthCount = monthCount,
    hasEnoughHistory = hasEnoughHistory,
    consistency =
    consistency.map {
        Consistency(
            it.name,
            it.presencePct,
            it.monthlyAvgAllMinor,
            it.monthlyAvgActiveMinor,
            it.cvAllMonths,
            it.totalMinor,
            it.color,
        )
    },
    growth =
    growth.map {
        Growth(
            it.name,
            it.firstHalfAvgMinor,
            it.secondHalfAvgMinor,
            it.growthPct,
            it.slopePerMonthMinor,
            it.totalMinor,
            it.color,
        )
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

internal fun DrillDownOut.toDomain(expenses: List<Expense>): DrillDown = DrillDown(
    from = storeDate(from),
    to = storeDate(to),
    totalMinor = totalMinor,
    count = count,
    avgPerTxMinor = avgPerTxMinor,
    sharePct = sharePct,
    baselineMinor = baselineMinor,
    changePct = changePct,
    months = months.map { value -> MonthValue(storeMonth(value.month), value.totalMinor) },
    tags = tags.map { DrillTag(it.id, it.name, it.color, it.totalMinor, it.count) },
    expenses = expenses,
)
