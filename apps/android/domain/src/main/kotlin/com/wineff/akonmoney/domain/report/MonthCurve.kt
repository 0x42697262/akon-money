package com.wineff.akonmoney.domain.report

import java.time.YearMonth

data class NormalMonth(val months: Int, val median: List<Long>, val low: List<Long>, val high: List<Long>)

data class MonthCurve(
    val month: YearMonth,
    val daysInMonth: Int,
    val elapsedDays: Int,
    val isCurrent: Boolean,
    val daily: List<Long>,
    val cumulative: List<Long>,
    val totalMinor: Long,
    val normal: NormalMonth?,
    val lastMonth: List<Long>,
    val projection: List<Long>,
    val projectedTotalMinor: Long?,
    val changeVsNormal: Double?,
    val perDayMinor: Long,
    val medianDayMinor: Long,
    val biggestDayMinor: Long,
    val biggestDay: Int?,
)
