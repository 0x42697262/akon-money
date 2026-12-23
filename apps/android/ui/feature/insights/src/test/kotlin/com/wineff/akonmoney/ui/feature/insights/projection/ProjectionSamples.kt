package com.wineff.akonmoney.ui.feature.insights.projection

import com.wineff.akonmoney.domain.report.CategoryProjection
import com.wineff.akonmoney.domain.report.MonthTotal
import com.wineff.akonmoney.domain.report.PacePoint
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ProjectionPoint
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.RemainingMonth
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.domain.report.YearEndCategory
import com.wineff.akonmoney.domain.report.YearEndReport
import java.time.LocalDate
import java.time.YearMonth

val OCT_2025: YearMonth = YearMonth.parse("2025-10")
val OCT_2026: YearMonth = YearMonth.parse("2026-10")
val NOV_2026: YearMonth = YearMonth.parse("2026-11")
val DEC_2026: YearMonth = YearMonth.parse("2026-12")

val MONTH_TOTALS =
    listOf(
        2_840_000L,
        3_015_000L,
        4_180_000L,
        2_790_000L,
        2_930_000L,
        3_120_000L,
        3_080_000L,
        3_345_000L,
        2_995_000L,
        3_210_000L,
        3_460_000L,
        3_190_000L,
        3_525_000L,
        1_480_000L,
    )

val ACTUAL: List<MonthTotal> = MONTH_TOTALS.mapIndexed { index, total ->
    MonthTotal(OCT_2025.plusMonths(index.toLong()), total)
}

val NEXT = ProjectionPoint(DEC_2026, 3_312_000L, 2_948_050L, 3_675_950L)

val FORECAST =
    listOf(
        NEXT,
        ProjectionPoint(DEC_2026.plusMonths(1), 3_312_000L, 2_797_200L, 3_826_800L),
        ProjectionPoint(DEC_2026.plusMonths(2), 3_312_000L, 2_681_400L, 3_942_600L),
    )

private val CATEGORY_NAMES =
    listOf(
        "Groceries",
        "Rent",
        "Dining out",
        "Transport",
        "Utilities",
        "Health",
        "Shopping",
        "Subscriptions",
        "Gifts",
        "Travel",
        "Pets",
    )

val CATEGORIES: List<CategoryProjection> =
    CATEGORY_NAMES.mapIndexed { index, name ->
        val base = (CATEGORY_NAMES.size - index) * 100_000L
        val recent = listOf(base * 90 / 100, base, base * 80 / 100, base * 110 / 100, base * 95 / 100, base)
        val peak = index == 2
        CategoryProjection(
            category = name,
            color = "#3D8BFD",
            recentMinor = recent,
            projectedMinor = if (peak) base * 125 / 100 else base,
            recentMaxMinor = base * 110 / 100,
            exceedsRecentMax = peak,
        )
    }

fun projectionReport(method: ProjectionMethod = ProjectionMethod.Weighted) = ProjectionReport(
    method = method,
    actual = ACTUAL,
    forecast = FORECAST,
    nextMonth = NEXT,
    threeMonthAverageMinor = 3_111_667L,
    directionPct = 6.44,
    byCategory = CATEGORIES,
)

private const val YEAR_DAYS = 365
private const val AS_OF_DAY = 318
private const val PACE_STEP = 7
private const val DAILY = 100_000L
private const val PRIOR_DAILY = 82_190L

val PACE: List<PacePoint> =
    ((1..YEAR_DAYS step PACE_STEP).toList() + YEAR_DAYS).map { day ->
        PacePoint(
            day = day,
            currentMinor = if (day <= AS_OF_DAY) day * DAILY else null,
            priorMinor = day * PRIOR_DAILY,
            projectionMinor = if (day >= AS_OF_DAY) day * DAILY else null,
        )
    }

val YEAR_CATEGORIES: List<YearEndCategory> =
    CATEGORY_NAMES.take(9).mapIndexed { index, name ->
        val prior = (9 - index) * 900_000L
        val projected = prior * (130 - index * 6) / 100
        YearEndCategory(
            name,
            "#3D8BFD",
            projected,
            prior,
            (projected - prior).toDouble() / prior * 100,
            projected > prior,
        )
    }

val REMAINING: List<RemainingMonth> =
    (1..12).map { month ->
        val key = YearMonth.of(2026, month)
        if (month <= 11) {
            RemainingMonth(key, 3_000_000L + month * 25_000L, null)
        } else {
            RemainingMonth(key, null, 3_100_000L)
        }
    }

fun yearEnd(traffic: TrafficLight = TrafficLight.Red, prior: Long = 30_000_000L) = YearEndReport(
    year = 2026,
    asOfDate = LocalDate.parse("2026-11-14"),
    asOfDay = AS_OF_DAY,
    daysInYear = YEAR_DAYS,
    ytdMinor = 31_800_000L,
    projectedAnnualMinor = 36_500_000L,
    spentPctOfProjection = 87.12,
    priorYearAnnualMinor = prior,
    traffic = traffic,
    pace = PACE,
    categories = YEAR_CATEGORIES,
    remainingMonths = REMAINING,
)

fun projectionData(
    method: ProjectionMethod = ProjectionMethod.Weighted,
    recorded: List<StoredProjection> = emptyList(),
) = ProjectionData(
    method = method,
    recorded = recorded,
    transactionCount = 412,
    report = projectionReport(method),
    yearEnd = yearEnd(),
)
