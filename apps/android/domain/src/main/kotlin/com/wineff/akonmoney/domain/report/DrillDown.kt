package com.wineff.akonmoney.domain.report

import com.wineff.akonmoney.domain.model.Expense
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

sealed interface DrillFilter {
    data class Group(val groupBy: GroupBy, val name: String) : DrillFilter

    data class Weekday(val day: DayOfWeek) : DrillFilter

    data class Month(val month: YearMonth) : DrillFilter

    data class Tier(val label: String) : DrillFilter
}

data class DrillTag(val id: Long, val name: String, val color: String, val total: Double, val count: Long)

data class MonthValue(val month: YearMonth, val total: Double)

data class DrillDown(
    val from: LocalDate,
    val to: LocalDate,
    val total: Double,
    val count: Long,
    val avgPerTx: Double,
    val sharePct: Double,
    val baseline: Double?,
    val changePct: Double?,
    val months: List<MonthValue>,
    val tags: List<DrillTag>,
    val expenses: List<Expense>,
)
