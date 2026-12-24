package com.wineff.akonmoney.domain.report

import java.time.LocalDate

enum class MomentumVerdict { Busier, Quieter, Same, NotEnough }

data class MomentumOptions(val thresholdMinor: Long? = null, val excludedTagIds: List<Long> = emptyList())

data class MomentumDay(val date: LocalDate, val totalMinor: Long, val otherBigMinor: Long, val future: Boolean)

data class MomentumOtherBuy(
    val id: Long,
    val date: LocalDate,
    val amountMinor: Long,
    val tagId: Long?,
    val category: String,
    val color: String,
)

data class MomentumPurchase(
    val id: Long,
    val date: LocalDate,
    val amountMinor: Long,
    val tagId: Long?,
    val category: String,
    val color: String,
    val tags: List<String>,
    val beforeTotalMinor: Long,
    val afterTotalMinor: Long,
    val baselineWeekMinor: Long,
    val ratio: Double,
    val stillCounting: Boolean,
    val daysElapsed: Int,
    val before: List<MomentumDay>,
    val after: List<MomentumDay>,
    val others: List<MomentumOtherBuy>,
    val othersTotalMinor: Long,
)

data class MomentumBin(val minRatio: Double?, val maxRatio: Double?, val count: Int)

data class MomentumCategoryAverage(
    val tagId: Long?,
    val category: String,
    val color: String,
    val count: Int,
    val averageRatio: Double,
)

data class MomentumRules(
    val floorMinor: Long,
    val topPercent: Double,
    val busierAt: Double,
    val quieterAt: Double,
    val minCounted: Int,
    val windowDays: Int,
)

data class MomentumReport(
    val rules: MomentumRules,
    val verdict: MomentumVerdict,
    val averageRatio: Double,
    val changePct: Double,
    val thresholdMinor: Long,
    val autoThresholdMinor: Long,
    val normalWeekMinor: Long,
    val normalDayMinor: Long,
    val transactionCount: Int,
    val countedCount: Int,
    val stillCountingCount: Int,
    val events: List<MomentumPurchase>,
    val bins: List<MomentumBin>,
    val byCategory: List<MomentumCategoryAverage>,
)
