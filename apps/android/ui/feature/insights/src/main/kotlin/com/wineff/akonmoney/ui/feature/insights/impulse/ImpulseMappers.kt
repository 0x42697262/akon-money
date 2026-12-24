package com.wineff.akonmoney.ui.feature.insights.impulse

import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.report.ImpulseRules
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatPercentPoints
import java.time.LocalDate
import java.time.YearMonth

fun impulseRange(period: InsightsPeriod, today: LocalDate): DateRange =
    if (period.range == InsightsRange.All) DateRange() else period.resolve(today)

fun impulseSummary(report: ImpulseReport, today: LocalDate): ImpulseSummary = report.current?.let { current ->
    ImpulseSummary.Ready(rate(current.ratePct), current.month, current.month == YearMonth.from(today))
} ?: ImpulseSummary.NoSpending

fun impulseEmpty(report: ImpulseReport): ImpulseEmpty? = when {
    report.historyCount == 0 -> ImpulseEmpty.NoHistory
    report.transactionCount == 0 || report.current == null -> ImpulseEmpty.NoSpending
    else -> null
}

internal fun rate(percent: Double): String = formatPercentPoints(percent, ImpulseConstants.PERCENT_DECIMALS)

internal fun money(minor: Long, format: CurrencyFormat): String = formatMoney(minor, format, FractionMode.Auto)

internal class ImpulseTags(tags: List<Tag>) {
    private val byId = tags.associateBy { it.id }

    fun of(tagId: Long, name: String, color: String): Tag =
        byId[tagId] ?: Tag(ImpulseConstants.FALLBACK_TAG_ID, name, color, "", isTransfer = false)

    fun known(ids: List<Long>): List<Tag> = ids.mapNotNull(byId::get)
}

internal fun headlineUi(
    report: ImpulseReport,
    today: LocalDate,
    format: CurrencyFormat,
    custom: Boolean,
    range: DateRange = DateRange(),
): HeadlineUi? {
    val current = report.current ?: return null
    return HeadlineUi(
        month = current.month,
        soFar = current.month == YearMonth.from(today),
        rate = rate(current.ratePct),
        total = money(current.smallTotalMinor, format),
        count = current.smallCount,
        purchases = current.purchaseCount,
        average = money(report.averageMinor, format),
        trend = report.trend,
        points = report.trendPoints,
        previousRate = report.previous?.let { rate(it.ratePct) },
        mostly = report.topTags.take(ImpulseConstants.MOSTLY_TAGS).map { it.name },
        threshold = money(report.thresholdMinor, format),
        custom = custom,
        tagCount = report.tagIds.size,
        previousWhole = cutsPreviousMonth(report, current.month, range),
    )
}

private fun cutsPreviousMonth(report: ImpulseReport, month: YearMonth, range: DateRange): Boolean {
    val previous = month.minusMonths(1)
    val from = range.from ?: return false
    return report.months.any { it.month == previous } && from.isAfter(previous.atDay(1))
}

internal fun topTagsUi(report: ImpulseReport, tags: ImpulseTags, format: CurrencyFormat): List<TopTagUi> {
    val largest = maxOf(1L, report.topTags.maxOfOrNull { it.totalMinor } ?: 0L)
    return report.topTags.take(ImpulseConstants.TOP_TAGS).map { top ->
        TopTagUi(
            tag = tags.of(top.tagId, top.name, top.color),
            total = money(top.totalMinor, format),
            count = top.count,
            fraction = top.totalMinor.toFloat() / largest,
        )
    }
}

fun monthBarsUi(report: ImpulseReport, format: CurrencyFormat): List<MonthBarUi> {
    val shown = report.months.takeLast(ImpulseConstants.MONTHS_SHOWN)
    val scale = maxOf(ImpulseConstants.MIN_RATE_SCALE, shown.maxOfOrNull { it.ratePct } ?: 0.0)
    return shown.map { month ->
        MonthBarUi(
            month = month.month,
            fraction = (month.ratePct / scale).toFloat().coerceIn(0f, 1f),
            rate = rate(month.ratePct),
            small = month.smallCount,
            purchases = month.purchaseCount,
            total = money(month.smallTotalMinor, format),
            current = month.month == report.current?.month,
        )
    }
}

internal fun weekdaysUi(report: ImpulseReport, format: CurrencyFormat): List<WeekdayUi> {
    val largest = maxOf(1, report.weekdays.maxOfOrNull { it.count } ?: 0)
    return report.weekdays.map {
        WeekdayUi(it.day, it.count, money(it.totalMinor, format), it.count.toFloat() / largest)
    }
}

fun heatUi(report: ImpulseReport, format: CurrencyFormat): List<HeatCellUi> {
    val largest = maxOf(1, report.heat.maxOfOrNull { it.count } ?: 0)
    return report.heat.map { cell ->
        val alpha =
            if (cell.count == 0) {
                0f
            } else {
                ImpulseConstants.MIN_HEAT_ALPHA + ImpulseConstants.HEAT_ALPHA_SPAN * cell.count / largest
            }
        HeatCellUi(cell.day, cell.part, cell.count, money(cell.totalMinor, format), alpha)
    }
}

fun dayPartsUi(rules: ImpulseRules): List<DayPartUi> {
    val starts = listOf(0) + rules.dayPartEndHours
    val ends = rules.dayPartEndHours + ImpulseConstants.HOURS_PER_DAY
    return ImpulseDayPart.entries.mapIndexedNotNull { index, part ->
        val start = starts.getOrNull(index) ?: return@mapIndexedNotNull null
        val end = ends.getOrNull(index) ?: return@mapIndexedNotNull null
        DayPartUi(part, start, end)
    }
}
