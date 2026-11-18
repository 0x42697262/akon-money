package com.wineff.akonmoney.domain.report

import java.time.YearMonth

data class IncomeStep(val from: YearMonth, val amountMinor: Long)

data class IncomeSteps(val steps: List<IncomeStep> = emptyList(), val saved: Boolean = false) {
    val newestFirst: List<IncomeStep> get() = steps.sortedByDescending { it.from }

    fun with(step: IncomeStep, replacing: YearMonth? = null): List<IncomeStep> =
        (steps.filter { it.from != step.from && it.from != replacing } + step).sortedBy { it.from }

    fun without(month: YearMonth): List<IncomeStep> = steps.filter { it.from != month }
}

enum class InflationTier {
    Excellent,
    Good,
    Moderate,
    HighCreep,
    Overshoot,
}

data class MonthSpending(val month: YearMonth, val spentMinor: Long)

data class InflationReport(
    val changeMonth: YearMonth,
    val beforeMonths: Int,
    val afterMonths: Int,
    val beforeAvgMinor: Long,
    val afterAvgMinor: Long,
    val incomeBeforeMinor: Long,
    val incomeAfterMinor: Long,
    val spendingMultiplier: Double,
    val incomeMultiplier: Double,
    val inflationRatio: Double,
    val tier: InflationTier,
    val extraSpendingPerMonthMinor: Long,
    val raisePerMonthMinor: Long,
    val shareOfRaise: Double?,
    val months: List<MonthSpending>,
    val changeIndex: Int,
)

sealed interface LifestyleInflation {
    data object NeedsIncome : LifestyleInflation

    data class NotEnoughData(
        val changeMonth: YearMonth,
        val beforeMonths: Int,
        val afterMonths: Int,
        val monthsMissing: Int,
    ) : LifestyleInflation

    data class Ready(val report: InflationReport) : LifestyleInflation
}
