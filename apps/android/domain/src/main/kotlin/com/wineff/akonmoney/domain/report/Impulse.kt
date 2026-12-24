package com.wineff.akonmoney.domain.report

import java.time.DayOfWeek
import java.time.YearMonth

enum class ImpulseTrend { Up, Down, Flat, NoEarlier }

enum class ImpulseDayPart { Night, Morning, Afternoon, Evening }

data class ImpulseOptions(val thresholdMinor: Long? = null, val tagIds: List<Long>? = null)

data class ImpulseMonth(
    val month: YearMonth,
    val smallCount: Int,
    val purchaseCount: Int,
    val smallTotalMinor: Long,
    val ratePct: Double,
)

data class ImpulseTag(val tagId: Long, val name: String, val color: String, val count: Int, val totalMinor: Long)

data class ImpulseWeekdayTotal(val day: DayOfWeek, val count: Int, val totalMinor: Long)

data class ImpulseTimeCell(val day: DayOfWeek, val part: ImpulseDayPart, val count: Int, val totalMinor: Long)

data class ImpulseRules(
    val percentile: Double,
    val stepMinor: Long,
    val floorMinor: Long,
    val capMinor: Long,
    val fallbackMinor: Long,
    val flatBandPts: Double,
    val dayPartEndHours: List<Int>,
)

data class ImpulseReport(
    val rules: ImpulseRules,
    val thresholdMinor: Long,
    val autoThresholdMinor: Long,
    val tagIds: List<Long>,
    val defaultTagIds: List<Long>,
    val usesDefaultTags: Boolean,
    val historyCount: Int,
    val transactionCount: Int,
    val current: ImpulseMonth?,
    val previous: ImpulseMonth?,
    val trend: ImpulseTrend,
    val trendDeltaPts: Double,
    val trendPoints: Int,
    val averageMinor: Long,
    val topTags: List<ImpulseTag>,
    val months: List<ImpulseMonth>,
    val weekdays: List<ImpulseWeekdayTotal>,
    val heat: List<ImpulseTimeCell>,
    val periodCount: Int,
    val periodTotalMinor: Long,
    val untimedCount: Int,
)
