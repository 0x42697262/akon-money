package com.wineff.akonmoney.domain.report

data class Baseline(
    val totalOutflows: Double,
    val trueSpending: Double,
    val numTransactions: Long,
    val dateRangeDays: Long,
    val activeSpendingDays: Long,
    val avgPerTransaction: Double,
    val avgPerActiveDay: Double,
    val avgDailyOverRange: Double,
    val median: Double,
)

data class Bucket(
    val key: String,
    val total: Double,
    val count: Long,
    val activeDays: Long,
    val avgPerTx: Double,
    val avgPerDay: Double,
)

data class MonthChange(val absChange: Double, val changePct: Double?)

data class GroupTotal(
    val name: String,
    val total: Double,
    val count: Long,
    val pctOfTotal: Double,
    val avgPerTx: Double,
    val color: String,
)

data class StackedMonthly(
    val months: List<String>,
    val series: List<String>,
    val colorOf: Map<String, String>,
    val matrix: Map<String, Map<String, Double>>,
)

data class TierBucket(val label: String, val total: Double, val count: Long, val pctOfTotal: Double)

data class Streak(val length: Long, val start: String, val end: String)

data class Gap(val days: Long, val from: String, val to: String)

data class DayTotal(val date: String, val total: Double, val count: Long)

data class TopTransaction(val id: Long, val date: String, val amount: Double, val category: String, val color: String)

data class Consistency(
    val name: String,
    val presencePct: Double,
    val monthlyAvgAll: Double,
    val monthlyAvgActive: Double,
    val cvAllMonths: Double,
    val total: Double,
    val color: String,
)

data class Growth(
    val name: String,
    val firstHalfAvg: Double,
    val secondHalfAvg: Double,
    val growthPct: Double?,
    val slopePerMonth: Double,
    val total: Double,
    val color: String,
)

data class DailyPoint(val date: String, val total: Double, val avg7: Double, val avg30: Double)

data class AnalyticsReport(
    val baseline: Baseline,
    val monthly: List<Bucket>,
    val weekdays: List<Bucket>,
    val monthChange: MonthChange,
    val categoryTotals: List<GroupTotal>,
    val tagTotals: List<GroupTotal>,
    val stackedByCategory: StackedMonthly,
    val stackedByTag: StackedMonthly,
    val tiers: List<TierBucket>,
    val streaks: List<Streak>,
    val gaps: List<Gap>,
    val topDays: List<DayTotal>,
    val topTransactions: List<TopTransaction>,
    val dailyPoints: List<DailyPoint>,
    val monthCount: Long,
    val hasEnoughHistory: Boolean,
    val consistency: List<Consistency> = emptyList(),
    val growth: List<Growth> = emptyList(),
)
