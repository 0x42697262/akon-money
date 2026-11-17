package com.wineff.akonmoney.domain.report

import java.time.LocalDate

enum class GroupBy {
    Category,
    Tag,
}

data class SpendingTier(val label: String, val minMinor: Long?, val maxMinor: Long?)

data class MonthPace(
    val month: String,
    val dayOfMonth: Int,
    val daysInMonth: Int,
    val spent: Double,
    val previousSameDay: Double?,
    val previousTotal: Double?,
    val changeVsPreviousPct: Double?,
    val projectedTotal: Double,
)

data class CategoryComparison(
    val name: String,
    val color: String,
    val total: Double,
    val sharePct: Double,
    val baseline: Double?,
    val changePct: Double?,
)

sealed interface Highlight {
    data class CategoryAbove(val name: String, val changePct: Double, val total: Double) : Highlight

    data class CategoryBelow(val name: String, val changePct: Double, val total: Double) : Highlight

    data class NewCategory(val name: String, val total: Double) : Highlight

    data class BiggestDay(val date: LocalDate, val total: Double, val count: Long) : Highlight
}

data class Overview(
    val from: LocalDate,
    val to: LocalDate,
    val days: Long,
    val total: Double,
    val count: Long,
    val categories: List<CategoryComparison>,
    val highlights: List<Highlight>,
)

data class CategorySeries(
    val months: List<String>,
    val values: List<Double>,
    val total: Double,
    val txnCount: Long,
    val presencePct: Double,
    val cvAllMonths: Double,
    val monthlyAvgActive: Double,
)
