package com.wineff.akonmoney.domain.report

import java.time.LocalDate
import java.time.YearMonth

enum class ProjectionMethod { Weighted, Trailing, Linear }

data class MonthTotal(val month: YearMonth, val total: Double)

data class ProjectionPoint(val month: YearMonth, val central: Double, val low: Double, val high: Double)

data class CategoryProjection(
    val category: String,
    val color: String,
    val recent: List<Double>,
    val projected: Double,
    val recentMax: Double,
    val exceedsRecentMax: Boolean,
)

data class ProjectionReport(
    val method: ProjectionMethod,
    val actual: List<MonthTotal>,
    val forecast: List<ProjectionPoint>,
    val nextMonth: ProjectionPoint?,
    val threeMonthAverage: Double,
    val directionPct: Double,
    val byCategory: List<CategoryProjection>,
)

enum class TrafficLight { Green, Amber, Red }

data class PacePoint(val day: Int, val current: Double?, val prior: Double?, val projection: Double?)

data class YearEndCategory(
    val category: String,
    val color: String,
    val projectedAnnual: Double,
    val priorAnnual: Double,
    val growthPct: Double?,
    val beatPrior: Boolean,
)

data class RemainingMonth(val month: YearMonth, val actual: Double?, val projected: Double?)

data class YearEndReport(
    val year: Int,
    val asOfDate: LocalDate,
    val asOfDay: Int,
    val daysInYear: Int,
    val ytd: Double,
    val projectedAnnual: Double,
    val spentPctOfProjection: Double,
    val priorYearAnnual: Double,
    val traffic: TrafficLight,
    val pace: List<PacePoint>,
    val categories: List<YearEndCategory>,
    val remainingMonths: List<RemainingMonth>,
)

data class StoredProjection(
    val targetMonth: String,
    val method: ProjectionMethod,
    val central: Double,
    val low: Double,
    val high: Double,
    val savedAt: String,
)

data class AccuracyRow(val month: YearMonth, val method: ProjectionMethod, val projected: Double, val actual: Double)

data class ProjectionData(
    val method: ProjectionMethod,
    val recorded: List<StoredProjection>,
    val transactionCount: Long,
    val report: ProjectionReport,
    val yearEnd: YearEndReport?,
)

object ProjectionRecords {
    const val ACCURACY_LIMIT = 12

    fun record(saved: List<StoredProjection>, entry: StoredProjection): List<StoredProjection> =
        saved.filterNot { it.targetMonth == entry.targetMonth && it.method == entry.method } + entry

    fun accuracy(saved: List<StoredProjection>, actual: List<MonthTotal>, before: YearMonth): List<AccuracyRow> {
        val totals = actual.filter { it.month < before }.associate { it.month.toString() to it }
        return saved
            .mapNotNull { stored ->
                totals[stored.targetMonth]?.let { AccuracyRow(it.month, stored.method, stored.central, it.total) }
            }.takeLast(ACCURACY_LIMIT)
    }
}
