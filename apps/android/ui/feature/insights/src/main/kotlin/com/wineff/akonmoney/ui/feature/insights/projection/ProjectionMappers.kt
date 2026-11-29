package com.wineff.akonmoney.ui.feature.insights.projection

import com.wineff.akonmoney.domain.report.CategoryProjection
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionRecords
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.YearEndCategory
import com.wineff.akonmoney.domain.report.YearEndReport
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMajor
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.YearMonth

internal fun projectionMoney(amount: Double, format: CurrencyFormat): String =
    formatMajor(amount, format, FractionMode.Never)

internal fun wholePercent(percent: Double): String =
    BigDecimal.valueOf(percent).setScale(0, RoundingMode.HALF_UP).toPlainString() + ProjectionConstants.PERCENT_SIGN

internal fun hasProjection(data: ProjectionData): Boolean = data.transactionCount > 0 && data.report.actual.isNotEmpty()

fun projectionSummary(data: ProjectionData, format: CurrencyFormat): ProjectionSummary {
    val next = data.report.nextMonth
    if (!hasProjection(data) || next == null) return ProjectionSummary.Empty
    return ProjectionSummary.Ready(
        low = projectionMoney(next.low, format),
        high = projectionMoney(next.high, format),
        year = data.yearEnd?.year,
        annual = data.yearEnd?.let { projectionMoney(it.projectedAnnual, format) },
    )
}

internal fun projectionUi(data: ProjectionData, format: CurrencyFormat, thisMonth: YearMonth): ProjectionUi {
    val report = data.report
    return ProjectionUi(
        next =
        report.nextMonth?.let { next ->
            NextMonthUi(
                month = next.month,
                low = projectionMoney(next.low, format),
                high = projectionMoney(next.high, format),
                central = projectionMoney(next.central, format),
                direction = formatSignedPercent(report.directionPct / ProjectionConstants.PERCENT),
            )
        },
        fan = fanUi(report, format),
        categories = report.byCategory.take(ProjectionConstants.TOP_CATEGORIES).map { categoryUi(it, format) },
        accuracy =
        ProjectionRecords.accuracy(data.recorded, report.actual, before = thisMonth).map {
            AccuracyBarUi(it.month, it.projected, it.actual)
        },
        recordedCount = data.recorded.size,
    )
}

private fun fanUi(report: ProjectionReport, format: CurrencyFormat): FanUi {
    val actual = report.actual.takeLast(ProjectionConstants.FAN_ACTUAL_MONTHS)
    val forecast = report.forecast
    val prefix = List(maxOf(0, actual.size - 1)) { null }
    val joint: List<Double?> = actual.lastOrNull()?.let { listOf(it.total) }.orEmpty()
    return FanUi(
        months = actual.map { it.month } + forecast.map { it.month },
        actual = actual.map { it.total } + forecast.map { null },
        projection = prefix + joint + forecast.map { it.central },
        low = prefix + joint + forecast.map { it.low },
        high = prefix + joint + forecast.map { it.high },
        nextCentral = report.nextMonth?.let { projectionMoney(it.central, format) },
    )
}

private fun categoryUi(category: CategoryProjection, format: CurrencyFormat): CategoryProjectionUi {
    val max = category.recentMax
    return CategoryProjectionUi(
        name = category.category,
        color = category.color,
        recent = category.recent.map { if (max > 0) (it / max).toFloat() else 0f },
        projected = projectionMoney(category.projected, format),
        newPeak = category.exceedsRecentMax,
    )
}

internal fun yearEndUi(report: YearEndReport, format: CurrencyFormat): YearEndUi {
    val categories = report.categories.take(ProjectionConstants.TOP_YEAR_CATEGORIES)
    val largest = categories.maxOfOrNull { maxOf(it.projectedAnnual, it.priorAnnual) }?.takeIf { it > 0 } ?: 1.0
    return YearEndUi(
        year = report.year,
        projectedAnnual = projectionMoney(report.projectedAnnual, format),
        ytd = projectionMoney(report.ytd, format),
        spentPercent = wholePercent(report.spentPctOfProjection),
        asOfDay = report.asOfDay,
        daysInYear = report.daysInYear,
        traffic = report.traffic,
        priorYear = report.priorYearAnnual.takeIf { it > 0 }?.let { projectionMoney(it, format) },
        pace =
        PaceUi(
            year = report.year,
            days = report.pace.map { it.day },
            current = report.pace.map { it.current },
            prior = report.pace.map { it.prior },
            projection = report.pace.map { it.projection },
        ),
        categories = categories.map { yearCategoryUi(it, largest, format) },
        remaining = report.remainingMonths.map { RemainingUi(it.month, it.actual, it.projected) },
    )
}

private fun yearCategoryUi(category: YearEndCategory, largest: Double, format: CurrencyFormat) = YearCategoryUi(
    name = category.category,
    color = category.color,
    projected = projectionMoney(category.projectedAnnual, format),
    prior = projectionMoney(category.priorAnnual, format),
    projectedFraction = (category.projectedAnnual / largest).toFloat(),
    priorFraction = (category.priorAnnual / largest).toFloat(),
)
