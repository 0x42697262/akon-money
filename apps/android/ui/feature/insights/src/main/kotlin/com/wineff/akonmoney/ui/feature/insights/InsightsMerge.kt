package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.Baseline
import com.wineff.akonmoney.domain.report.Bucket
import com.wineff.akonmoney.domain.report.CategoryComparison
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillTag
import com.wineff.akonmoney.domain.report.GroupTotal
import com.wineff.akonmoney.domain.report.MonthChange
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.StackedMonthly
import com.wineff.akonmoney.domain.report.TierBucket
import java.time.YearMonth

internal fun monthRuns(months: List<YearMonth>): List<List<YearMonth>> {
    val runs = mutableListOf<MutableList<YearMonth>>()
    months.sorted().forEach { month ->
        val last = runs.lastOrNull()
        if (last != null && last.last().plusMonths(1) == month) last += month else runs += mutableListOf(month)
    }
    return runs
}

private fun share(part: Double, whole: Double): Double = if (whole >
    0
) {
    part / whole * InsightsConstants.PERCENT
} else {
    0.0
}

private fun average(total: Double, count: Long): Double = if (count > 0) total / count else 0.0

internal fun mergeOverviews(parts: List<Overview>): Overview {
    val total = parts.sumOf { it.total }
    val categories =
        parts
            .flatMap { it.categories }
            .groupBy { it.name }
            .map { (name, list) ->
                val sum = list.sumOf { it.total }
                CategoryComparison(name, list.first().color, sum, share(sum, total), null, null)
            }.sortedByDescending { it.total }
    return Overview(
        from = parts.first().from,
        to = parts.last().to,
        days = parts.sumOf { it.days },
        total = total,
        count = parts.sumOf { it.count },
        categories = categories,
        highlights = emptyList(),
    )
}

private fun mergeGroups(groups: List<GroupTotal>, total: Double): List<GroupTotal> = groups
    .groupBy { it.name }
    .map { (name, list) ->
        val sum = list.sumOf { it.total }
        val count = list.sumOf { it.count }
        GroupTotal(name, sum, count, share(sum, total), average(sum, count), list.first().color)
    }.sortedByDescending { it.total }

private fun mergeBuckets(buckets: List<Bucket>): List<Bucket> = buckets
    .groupBy { it.key }
    .map { (key, list) ->
        val sum = list.sumOf { it.total }
        val count = list.sumOf { it.count }
        val days = list.sumOf { it.activeDays }
        Bucket(key, sum, count, days, average(sum, count), average(sum, days))
    }

private fun mergeStacked(parts: List<StackedMonthly>): StackedMonthly = StackedMonthly(
    months = parts.flatMap { it.months }.distinct(),
    series = parts.flatMap { it.series }.distinct(),
    colorOf = parts.fold(emptyMap()) { all, part -> all + part.colorOf },
    matrix = parts.fold(emptyMap()) { all, part -> all + part.matrix },
)

private fun mergeBaseline(parts: List<Baseline>): Baseline {
    val spending = parts.sumOf { it.trueSpending }
    val count = parts.sumOf { it.numTransactions }
    val days = parts.sumOf { it.dateRangeDays }
    val active = parts.sumOf { it.activeSpendingDays }
    return Baseline(
        totalOutflows = parts.sumOf { it.totalOutflows },
        trueSpending = spending,
        numTransactions = count,
        dateRangeDays = days,
        activeSpendingDays = active,
        avgPerTransaction = average(spending, count),
        avgPerActiveDay = average(spending, active),
        avgDailyOverRange = average(spending, days),
        median = Double.NaN,
    )
}

internal fun mergeReports(parts: List<AnalyticsReport>): AnalyticsReport {
    val baseline = mergeBaseline(parts.map { it.baseline })
    val total = baseline.trueSpending
    return AnalyticsReport(
        baseline = baseline,
        monthly = parts.flatMap { it.monthly },
        weekdays = mergeBuckets(parts.flatMap { it.weekdays }),
        monthChange = MonthChange(0.0, null),
        categoryTotals = mergeGroups(parts.flatMap { it.categoryTotals }, total),
        tagTotals = mergeGroups(parts.flatMap { it.tagTotals }, total),
        stackedByCategory = mergeStacked(parts.map { it.stackedByCategory }),
        stackedByTag = mergeStacked(parts.map { it.stackedByTag }),
        tiers =
        parts.flatMap { it.tiers }.groupBy { it.label }.map { (label, list) ->
            val sum = list.sumOf { it.total }
            TierBucket(label, sum, list.sumOf { it.count }, share(sum, total))
        },
        streaks = parts.flatMap { it.streaks },
        gaps = parts.flatMap { it.gaps },
        topDays = parts.flatMap { it.topDays }.sortedByDescending { it.total }.take(InsightsConstants.TOP_ROWS),
        topTransactions =
        parts.flatMap { it.topTransactions }.sortedByDescending { it.amount }.take(InsightsConstants.TOP_ROWS),
        dailyPoints = parts.flatMap { it.dailyPoints },
        monthCount = parts.sumOf { it.monthCount },
        hasEnoughHistory = parts.all { it.hasEnoughHistory },
    )
}

internal fun mergeDrills(parts: List<DrillDown>, months: DrillDown): DrillDown {
    val total = parts.sumOf { it.total }
    val count = parts.sumOf { it.count }
    val spending = parts.sumOf { if (it.sharePct > 0) it.total / it.sharePct * InsightsConstants.PERCENT else 0.0 }
    return DrillDown(
        from = parts.first().from,
        to = parts.last().to,
        total = total,
        count = count,
        avgPerTx = average(total, count),
        sharePct = share(total, spending),
        baseline = null,
        changePct = null,
        months = months.months,
        tags =
        parts.flatMap { it.tags }.groupBy { it.id }.map { (id, list) ->
            DrillTag(id, list.first().name, list.first().color, list.sumOf { it.total }, list.sumOf { it.count })
        }.sortedByDescending { it.total },
        expenses = parts.flatMap { it.expenses }.sortedByDescending { it.spentAt },
    )
}
