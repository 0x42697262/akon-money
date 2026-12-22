package com.wineff.akonmoney.domain.report

data class Baseline(
    val totalOutflowsMinor: Long,
    val trueSpendingMinor: Long,
    val numTransactions: Long,
    val dateRangeDays: Long,
    val activeSpendingDays: Long,
    val avgPerTransactionMinor: Long,
    val avgPerActiveDayMinor: Long,
    val avgDailyOverRangeMinor: Long,
    val medianMinor: Long?,
)

data class Bucket(
    val key: String,
    val totalMinor: Long,
    val count: Long,
    val activeDays: Long,
    val avgPerTxMinor: Long,
    val avgPerDayMinor: Long,
)

data class MonthChange(val absChangeMinor: Long, val changePct: Double?)

data class GroupTotal(
    val name: String,
    val totalMinor: Long,
    val count: Long,
    val pctOfTotal: Double,
    val avgPerTxMinor: Long,
    val color: String,
)

data class StackedMonthly(
    val months: List<String>,
    val series: List<String>,
    val colorOf: Map<String, String>,
    val matrixMinor: Map<String, Map<String, Long>>,
)

data class TierBucket(val label: String, val totalMinor: Long, val count: Long, val pctOfTotal: Double)

data class Streak(val length: Long, val start: String, val end: String)

data class Gap(val days: Long, val from: String, val to: String)

data class DayTotal(val date: String, val totalMinor: Long, val count: Long)

data class TopTransaction(
    val id: Long,
    val date: String,
    val amountMinor: Long,
    val category: String,
    val color: String,
)

data class Consistency(
    val name: String,
    val presencePct: Double,
    val monthlyAvgAllMinor: Long,
    val monthlyAvgActiveMinor: Long,
    val cvAllMonths: Double,
    val totalMinor: Long,
    val color: String,
)

data class Growth(
    val name: String,
    val firstHalfAvgMinor: Long,
    val secondHalfAvgMinor: Long,
    val growthPct: Double?,
    val slopePerMonthMinor: Long,
    val totalMinor: Long,
    val color: String,
)

data class DailyPoint(val date: String, val totalMinor: Long, val avg7Minor: Long, val avg30Minor: Long)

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
