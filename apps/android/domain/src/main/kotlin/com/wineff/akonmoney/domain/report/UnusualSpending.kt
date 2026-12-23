package com.wineff.akonmoney.domain.report

import java.time.LocalDate
import java.time.YearMonth

enum class UnusualSeverity { Notable, Unusual, Extreme }

data class UnusualExpense(
    val id: Long,
    val date: LocalDate,
    val amountMinor: Long,
    val category: String,
    val color: String,
    val zScore: Double,
    val severity: UnusualSeverity,
    val medianMinor: Long,
    val multipleOfMedian: Double?,
    val note: String,
)

data class UnusualRate(val month: YearMonth, val flagged: Long, val total: Long, val rate: Double)

data class UnusualHeatCell(val category: String, val month: YearMonth, val count: Long)

enum class SpikeKind { Spike, FreshReturn, FreshSpike }

data class SpendingSpike(
    val id: Long,
    val date: LocalDate,
    val amountMinor: Long,
    val category: String,
    val color: String,
    val rollingMedianMinor: Long,
    val last30MaxMinor: Long,
    val gapDays: Long?,
    val ratioToMedian: Double?,
    val ratioToMax: Double?,
    val kind: SpikeKind,
    val note: String,
)

data class ActivePeriod(val start: LocalDate, val end: LocalDate)

data class ReturnMark(val date: LocalDate, val gapDays: Long)

data class ReturnLane(
    val category: String,
    val color: String,
    val periods: List<ActivePeriod>,
    val marks: List<ReturnMark>,
)

data class UnusualSpending(
    val transactionCount: Long,
    val expenses: List<UnusualExpense>,
    val rates: List<UnusualRate>,
    val baselinePct: Double,
    val heatMonths: List<YearMonth>,
    val heatCategories: List<String>,
    val heat: List<UnusualHeatCell>,
    val spikes: List<SpendingSpike>,
    val returns: List<ReturnLane>,
    val first: LocalDate?,
    val last: LocalDate?,
) {
    companion object {
        const val NOTE_LIMIT = 60

        val EMPTY =
            UnusualSpending(
                transactionCount = 0,
                expenses = emptyList(),
                rates = emptyList(),
                baselinePct = 0.0,
                heatMonths = emptyList(),
                heatCategories = emptyList(),
                heat = emptyList(),
                spikes = emptyList(),
                returns = emptyList(),
                first = null,
                last = null,
            )
    }
}
