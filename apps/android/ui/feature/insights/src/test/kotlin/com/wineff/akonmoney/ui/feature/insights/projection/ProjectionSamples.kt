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
        28_400.0,
        30_150.0,
        41_800.0,
        27_900.0,
        29_300.0,
        31_200.0,
        30_800.0,
        33_450.0,
        29_950.0,
        32_100.0,
        34_600.0,
        31_900.0,
        35_250.0,
        14_800.0,
    )

val ACTUAL: List<MonthTotal> = MONTH_TOTALS.mapIndexed { index, total ->
    MonthTotal(OCT_2025.plusMonths(index.toLong()), total)
}

val NEXT = ProjectionPoint(DEC_2026, 33_120.0, 29_480.5, 36_759.5)

val FORECAST =
    listOf(
        NEXT,
        ProjectionPoint(DEC_2026.plusMonths(1), 33_120.0, 27_972.0, 38_268.0),
        ProjectionPoint(DEC_2026.plusMonths(2), 33_120.0, 26_814.0, 39_426.0),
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
        val base = (CATEGORY_NAMES.size - index) * 1_000.0
        val recent = listOf(base * 0.9, base, base * 0.8, base * 1.1, base * 0.95, base)
        val peak = index == 2
        CategoryProjection(
            category = name,
            color = "#3D8BFD",
            recent = recent,
            projected = if (peak) base * 1.25 else base,
            recentMax = base * 1.1,
            exceedsRecentMax = peak,
        )
    }

fun projectionReport(method: ProjectionMethod = ProjectionMethod.Weighted) = ProjectionReport(
    method = method,
    actual = ACTUAL,
    forecast = FORECAST,
    nextMonth = NEXT,
    threeMonthAverage = 31_116.67,
    directionPct = 6.44,
    byCategory = CATEGORIES,
)

private const val YEAR_DAYS = 365
private const val AS_OF_DAY = 318
private const val PACE_STEP = 7
private const val DAILY = 1_000.0
private const val PRIOR_DAILY = 821.9

val PACE: List<PacePoint> =
    ((1..YEAR_DAYS step PACE_STEP).toList() + YEAR_DAYS).map { day ->
        PacePoint(
            day = day,
            current = if (day <= AS_OF_DAY) day * DAILY else null,
            prior = day * PRIOR_DAILY,
            projection = if (day >= AS_OF_DAY) day * DAILY else null,
        )
    }

val YEAR_CATEGORIES: List<YearEndCategory> =
    CATEGORY_NAMES.take(9).mapIndexed { index, name ->
        val prior = (9 - index) * 9_000.0
        val projected = prior * (1.3 - index * 0.06)
        YearEndCategory(name, "#3D8BFD", projected, prior, (projected - prior) / prior * 100, projected > prior)
    }

val REMAINING: List<RemainingMonth> =
    (1..12).map { month ->
        val key = YearMonth.of(2026, month)
        if (month <= 11) RemainingMonth(key, 30_000.0 + month * 250, null) else RemainingMonth(key, null, 31_000.0)
    }

fun yearEnd(traffic: TrafficLight = TrafficLight.Red, prior: Double = 300_000.0) = YearEndReport(
    year = 2026,
    asOfDate = LocalDate.parse("2026-11-14"),
    asOfDay = AS_OF_DAY,
    daysInYear = YEAR_DAYS,
    ytd = 318_000.0,
    projectedAnnual = 365_000.0,
    spentPctOfProjection = 87.12,
    priorYearAnnual = prior,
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
