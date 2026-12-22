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
    val spentMinor: Long,
    val previousSameDayMinor: Long?,
    val previousTotalMinor: Long?,
    val changeVsPreviousMinor: Long?,
    val changeVsPreviousPct: Double?,
    val projectedTotalMinor: Long,
)

data class CategoryComparison(
    val name: String,
    val color: String,
    val totalMinor: Long,
    val sharePct: Double,
    val baselineMinor: Long?,
    val changePct: Double?,
)

sealed interface Highlight {
    data class CategoryAbove(val name: String, val changePct: Double, val totalMinor: Long) : Highlight

    data class CategoryBelow(val name: String, val changePct: Double, val totalMinor: Long) : Highlight

    data class NewCategory(val name: String, val totalMinor: Long) : Highlight

    data class BiggestDay(val date: LocalDate, val totalMinor: Long, val count: Long) : Highlight
}

data class Overview(
    val from: LocalDate,
    val to: LocalDate,
    val days: Long,
    val totalMinor: Long,
    val perDayMinor: Long,
    val count: Long,
    val categories: List<CategoryComparison>,
    val highlights: List<Highlight>,
)

data class CategorySeries(
    val months: List<String>,
    val valuesMinor: List<Long>,
    val totalMinor: Long,
    val txnCount: Long,
    val presencePct: Double,
    val cvAllMonths: Double,
    val monthlyAvgActiveMinor: Long,
)
