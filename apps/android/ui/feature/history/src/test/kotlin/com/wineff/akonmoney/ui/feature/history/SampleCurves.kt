package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.NormalMonth
import java.time.LocalDate
import java.time.YearMonth

private const val NORMAL_MONTHS = 12
private const val LOW_SHARE = 0.8
private const val HIGH_SHARE = 1.25

fun sampleCurve(
    month: YearMonth,
    daily: List<Long>,
    today: LocalDate,
    normalDaily: Long? = null,
    change: Double? = null,
): MonthCurve {
    val days = month.lengthOfMonth()
    val isCurrent = YearMonth.from(today) == month
    val elapsed = if (isCurrent) today.dayOfMonth else days
    val counted = daily.take(elapsed) + List((elapsed - daily.size).coerceAtLeast(0)) { 0L }
    val cumulative = counted.runningReduce(Long::plus)
    val total = cumulative.lastOrNull() ?: 0L
    val median = normalDaily?.let { per -> (1..days).map { it * per } }
    val normal =
        median?.let {
            NormalMonth(
                NORMAL_MONTHS,
                it,
                it.map { value -> (value * LOW_SHARE).toLong() },
                it.map { value -> (value * HIGH_SHARE).toLong() },
            )
        }
    val rate = if (elapsed > 0) total / elapsed else 0L
    val projection = if (isCurrent) (elapsed..days).map { total + rate * (it - elapsed) } else emptyList()
    val biggest = counted.withIndex().filter { it.value > 0 }.maxByOrNull { it.value }
    return MonthCurve(
        month = month,
        daysInMonth = days,
        elapsedDays = elapsed,
        isCurrent = isCurrent,
        daily = counted,
        cumulative = cumulative,
        totalMinor = total,
        normal = normal,
        lastMonth = median?.map { (it * LOW_SHARE).toLong() }.orEmpty(),
        projection = projection,
        projectedTotalMinor = projection.lastOrNull(),
        changeVsNormal = change,
        perDayMinor = rate,
        medianDayMinor = counted.sorted().let { it[it.size / 2] },
        biggestDayMinor = biggest?.value ?: 0L,
        biggestDay = biggest?.index?.plus(1),
    )
}
