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
import kotlin.math.roundToLong

internal fun monthRuns(months: List<YearMonth>): List<List<YearMonth>> {
    val runs = mutableListOf<MutableList<YearMonth>>()
    months.sorted().forEach { month ->
        val last = runs.lastOrNull()
        if (last != null && last.last().plusMonths(1) == month) last += month else runs += mutableListOf(month)
    }
    return runs
}

private fun share(part: Long, whole: Long): Double = if (whole >
    0
) {
    part.toDouble() / whole * InsightsConstants.PERCENT
} else {
    0.0
}

private fun average(total: Long, count: Long): Long = if (count > 0) (total.toDouble() / count).roundToLong() else 0L

internal fun mergeOverviews(parts: List<Overview>): Overview {
    val total = parts.sumOf { it.totalMinor }
    val categories =
        parts
            .flatMap { it.categories }
            .groupBy { it.name }
            .map { (name, list) ->
                val sum = list.sumOf { it.totalMinor }
                CategoryComparison(name, list.first().color, sum, share(sum, total), null, null)
            }.sortedByDescending { it.totalMinor }
    val days = parts.sumOf { it.days }
    return Overview(
        from = parts.first().from,
        to = parts.last().to,
        days = days,
        totalMinor = total,
        perDayMinor = average(total, days),
        count = parts.sumOf { it.count },
        categories = categories,
        highlights = emptyList(),
    )
}

private fun mergeGroups(groups: List<GroupTotal>, total: Long): List<GroupTotal> = groups
    .groupBy { it.name }
    .map { (name, list) ->
        val sum = list.sumOf { it.totalMinor }
        val count = list.sumOf { it.count }
        GroupTotal(name, sum, count, share(sum, total), average(sum, count), list.first().color)
    }.sortedByDescending { it.totalMinor }

private fun mergeBuckets(buckets: List<Bucket>): List<Bucket> = buckets
    .groupBy { it.key }
    .map { (key, list) ->
        val sum = list.sumOf { it.totalMinor }
        val count = list.sumOf { it.count }
        val days = list.sumOf { it.activeDays }
        Bucket(key, sum, count, days, average(sum, count), average(sum, days))
    }

private fun mergeStacked(parts: List<StackedMonthly>): StackedMonthly = StackedMonthly(
    months = parts.flatMap { it.months }.distinct(),
    series = parts.flatMap { it.series }.distinct(),
    colorOf = parts.fold(emptyMap()) { all, part -> all + part.colorOf },
    matrixMinor = parts.fold(emptyMap()) { all, part -> all + part.matrixMinor },
)

private fun mergeBaseline(parts: List<Baseline>): Baseline {
    val spending = parts.sumOf { it.trueSpendingMinor }
    val count = parts.sumOf { it.numTransactions }
    val days = parts.sumOf { it.dateRangeDays }
    val active = parts.sumOf { it.activeSpendingDays }
    return Baseline(
        totalOutflowsMinor = parts.sumOf { it.totalOutflowsMinor },
        trueSpendingMinor = spending,
        numTransactions = count,
        dateRangeDays = days,
        activeSpendingDays = active,
        avgPerTransactionMinor = average(spending, count),
        avgPerActiveDayMinor = average(spending, active),
        avgDailyOverRangeMinor = average(spending, days),
        medianMinor = null,
    )
}

internal fun mergeReports(parts: List<AnalyticsReport>): AnalyticsReport {
    val baseline = mergeBaseline(parts.map { it.baseline })
    val total = baseline.trueSpendingMinor
    return AnalyticsReport(
        baseline = baseline,
        monthly = parts.flatMap { it.monthly },
        weekdays = mergeBuckets(parts.flatMap { it.weekdays }),
        monthChange = MonthChange(0L, null),
        categoryTotals = mergeGroups(parts.flatMap { it.categoryTotals }, total),
        tagTotals = mergeGroups(parts.flatMap { it.tagTotals }, total),
        stackedByCategory = mergeStacked(parts.map { it.stackedByCategory }),
        stackedByTag = mergeStacked(parts.map { it.stackedByTag }),
        tiers =
        parts.flatMap { it.tiers }.groupBy { it.label }.map { (label, list) ->
            val sum = list.sumOf { it.totalMinor }
            TierBucket(label, sum, list.sumOf { it.count }, share(sum, total))
        },
        streaks = parts.flatMap { it.streaks },
        gaps = parts.flatMap { it.gaps },
        topDays = parts.flatMap { it.topDays }.sortedByDescending { it.totalMinor }.take(InsightsConstants.TOP_ROWS),
        topTransactions =
        parts.flatMap { it.topTransactions }.sortedByDescending { it.amountMinor }.take(InsightsConstants.TOP_ROWS),
        dailyPoints = parts.flatMap { it.dailyPoints },
        monthCount = parts.sumOf { it.monthCount },
        hasEnoughHistory = parts.all { it.hasEnoughHistory },
    )
}

internal fun mergeDrills(parts: List<DrillDown>, months: DrillDown): DrillDown {
    val total = parts.sumOf { it.totalMinor }
    val count = parts.sumOf { it.count }
    val spending = parts.sumOf { if (it.sharePct > 0) it.totalMinor / it.sharePct * InsightsConstants.PERCENT else 0.0 }
    return DrillDown(
        from = parts.first().from,
        to = parts.last().to,
        totalMinor = total,
        count = count,
        avgPerTxMinor = average(total, count),
        sharePct = if (spending > 0) total / spending * InsightsConstants.PERCENT else 0.0,
        baselineMinor = null,
        changePct = null,
        months = months.months,
        tags =
        parts.flatMap { it.tags }.groupBy { it.id }.map { (id, list) ->
            DrillTag(id, list.first().name, list.first().color, list.sumOf { it.totalMinor }, list.sumOf { it.count })
        }.sortedByDescending { it.totalMinor },
        expenses = parts.flatMap { it.expenses }.sortedByDescending { it.spentAt },
    )
}
