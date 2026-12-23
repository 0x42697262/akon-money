package com.wineff.akonmoney.ui.feature.insights.projection

import com.wineff.akonmoney.domain.report.CategoryProjection
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionRecords
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.YearEndCategory
import com.wineff.akonmoney.domain.report.YearEndReport
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import com.wineff.akonmoney.ui.core.format.formatUnsignedPercent
import java.time.YearMonth

internal fun projectionMoney(minor: Long, format: CurrencyFormat): String =
    formatMoney(minor, format, FractionMode.Never)

internal fun wholePercent(percent: Double): String = formatUnsignedPercent(percent / ProjectionConstants.PERCENT)

internal fun hasProjection(data: ProjectionData): Boolean = data.transactionCount > 0 && data.report.actual.isNotEmpty()

fun projectionSummary(data: ProjectionData, format: CurrencyFormat): ProjectionSummary {
    val next = data.report.nextMonth
    if (!hasProjection(data) || next == null) return ProjectionSummary.Empty
    return ProjectionSummary.Ready(
        low = projectionMoney(next.lowMinor, format),
        high = projectionMoney(next.highMinor, format),
        year = data.yearEnd?.year,
        annual = data.yearEnd?.let { projectionMoney(it.projectedAnnualMinor, format) },
    )
}

internal fun projectionUi(data: ProjectionData, format: CurrencyFormat, thisMonth: YearMonth): ProjectionUi {
    val report = data.report
    return ProjectionUi(
        next =
        report.nextMonth?.let { next ->
            NextMonthUi(
                month = next.month,
                low = projectionMoney(next.lowMinor, format),
                high = projectionMoney(next.highMinor, format),
                central = projectionMoney(next.centralMinor, format),
                direction = formatSignedPercent(report.directionPct / ProjectionConstants.PERCENT),
            )
        },
        fan = fanUi(report, format),
        categories = report.byCategory.take(ProjectionConstants.TOP_CATEGORIES).map { categoryUi(it, format) },
        accuracy =
        ProjectionRecords.accuracy(data.recorded, report.actual, before = thisMonth).map {
            AccuracyBarUi(it.month, it.projectedMinor.toDouble(), it.actualMinor.toDouble())
        },
        recordedCount = data.recorded.size,
    )
}

private fun fanUi(report: ProjectionReport, format: CurrencyFormat): FanUi {
    val actual = report.actual.takeLast(ProjectionConstants.FAN_ACTUAL_MONTHS)
    val forecast = report.forecast
    val prefix = List(maxOf(0, actual.size - 1)) { null }
    val joint: List<Double?> = actual.lastOrNull()?.let { listOf(it.totalMinor.toDouble()) }.orEmpty()
    return FanUi(
        months = actual.map { it.month } + forecast.map { it.month },
        actual = actual.map { it.totalMinor.toDouble() } + forecast.map { null },
        projection = prefix + joint + forecast.map { it.centralMinor.toDouble() },
        low = prefix + joint + forecast.map { it.lowMinor.toDouble() },
        high = prefix + joint + forecast.map { it.highMinor.toDouble() },
        nextCentral = report.nextMonth?.let { projectionMoney(it.centralMinor, format) },
    )
}

private fun categoryUi(category: CategoryProjection, format: CurrencyFormat): CategoryProjectionUi {
    val max = category.recentMaxMinor.toDouble()
    return CategoryProjectionUi(
        name = category.category,
        color = category.color,
        recent = category.recentMinor.map { if (max > 0) (it.toDouble() / max).toFloat() else 0f },
        projected = projectionMoney(category.projectedMinor, format),
        newPeak = category.exceedsRecentMax,
    )
}

internal fun yearEndUi(report: YearEndReport, format: CurrencyFormat): YearEndUi {
    val categories = report.categories.take(ProjectionConstants.TOP_YEAR_CATEGORIES)
    val largest =
        categories.maxOfOrNull { maxOf(it.projectedAnnualMinor, it.priorAnnualMinor) }?.takeIf { it > 0 }?.toDouble()
            ?: 1.0
    return YearEndUi(
        year = report.year,
        projectedAnnual = projectionMoney(report.projectedAnnualMinor, format),
        ytd = projectionMoney(report.ytdMinor, format),
        spentPercent = wholePercent(report.spentPctOfProjection),
        asOfDay = report.asOfDay,
        daysInYear = report.daysInYear,
        traffic = report.traffic,
        priorYear = report.priorYearAnnualMinor.takeIf { it > 0 }?.let { projectionMoney(it, format) },
        pace =
        PaceUi(
            year = report.year,
            days = report.pace.map { it.day },
            current = report.pace.map { it.currentMinor?.toDouble() },
            prior = report.pace.map { it.priorMinor?.toDouble() },
            projection = report.pace.map { it.projectionMinor?.toDouble() },
        ),
        categories = categories.map { yearCategoryUi(it, largest, format) },
        remaining =
        report.remainingMonths.map { RemainingUi(it.month, it.actualMinor?.toDouble(), it.projectedMinor?.toDouble()) },
    )
}

private fun yearCategoryUi(category: YearEndCategory, largest: Double, format: CurrencyFormat) = YearCategoryUi(
    name = category.category,
    color = category.color,
    projected = projectionMoney(category.projectedAnnualMinor, format),
    prior = projectionMoney(category.priorAnnualMinor, format),
    projectedFraction = (category.projectedAnnualMinor.toDouble() / largest).toFloat(),
    priorFraction = (category.priorAnnualMinor.toDouble() / largest).toFloat(),
)
