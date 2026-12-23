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

data class DrillPart(val filter: DrillFilter, val from: LocalDate, val to: LocalDate)

data class DrillTag(val id: Long, val name: String, val color: String, val totalMinor: Long, val count: Long)

data class MonthValue(val month: YearMonth, val totalMinor: Long)

data class DrillDown(
    val from: LocalDate,
    val to: LocalDate,
    val totalMinor: Long,
    val count: Long,
    val avgPerTxMinor: Long,
    val sharePct: Double,
    val baselineMinor: Long?,
    val changePct: Double?,
    val months: List<MonthValue>,
    val tags: List<DrillTag>,
    val expenses: List<Expense>,
)
