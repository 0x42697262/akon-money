package com.wineff.akonmoney.domain.report

import java.time.LocalDate
import java.time.YearMonth

enum class ProjectionMethod { Weighted, Trailing, Linear }

data class MonthTotal(val month: YearMonth, val totalMinor: Long)

data class ProjectionPoint(val month: YearMonth, val centralMinor: Long, val lowMinor: Long, val highMinor: Long)

data class CategoryProjection(
    val category: String,
    val color: String,
    val recentMinor: List<Long>,
    val projectedMinor: Long,
    val recentMaxMinor: Long,
    val exceedsRecentMax: Boolean,
)

data class ProjectionReport(
    val method: ProjectionMethod,
    val actual: List<MonthTotal>,
    val forecast: List<ProjectionPoint>,
    val nextMonth: ProjectionPoint?,
    val threeMonthAverageMinor: Long,
    val directionPct: Double,
    val byCategory: List<CategoryProjection>,
)

enum class TrafficLight { Green, Amber, Red }

data class PacePoint(val day: Int, val currentMinor: Long?, val priorMinor: Long?, val projectionMinor: Long?)

data class YearEndCategory(
    val category: String,
    val color: String,
    val projectedAnnualMinor: Long,
    val priorAnnualMinor: Long,
    val growthPct: Double?,
    val beatPrior: Boolean,
)

data class RemainingMonth(val month: YearMonth, val actualMinor: Long?, val projectedMinor: Long?)

data class YearEndReport(
    val year: Int,
    val asOfDate: LocalDate,
    val asOfDay: Int,
    val daysInYear: Int,
    val ytdMinor: Long,
    val projectedAnnualMinor: Long,
    val spentPctOfProjection: Double,
    val priorYearAnnualMinor: Long,
    val traffic: TrafficLight,
    val pace: List<PacePoint>,
    val categories: List<YearEndCategory>,
    val remainingMonths: List<RemainingMonth>,
)

data class StoredProjection(
    val targetMonth: String,
    val method: ProjectionMethod,
    val centralMinor: Long,
    val lowMinor: Long,
    val highMinor: Long,
    val savedAt: String,
)

data class AccuracyRow(
    val month: YearMonth,
    val method: ProjectionMethod,
    val projectedMinor: Long,
    val actualMinor: Long,
)

data class ProjectionData(
    val method: ProjectionMethod,
    val recorded: List<StoredProjection>,
    val transactionCount: Long,
    val report: ProjectionReport,
    val yearEnd: YearEndReport?,
)

object ProjectionRecords {
    const val ACCURACY_LIMIT = 12

    fun accuracy(saved: List<StoredProjection>, actual: List<MonthTotal>, before: YearMonth): List<AccuracyRow> {
        val totals = actual.filter { it.month < before }.associate { it.month.toString() to it }
        return saved
            .mapNotNull { stored ->
                totals[stored.targetMonth]?.let {
                    AccuracyRow(it.month, stored.method, stored.centralMinor, it.totalMinor)
                }
            }.takeLast(ACCURACY_LIMIT)
    }
}
