package com.wineff.akonmoney.ui.feature.insights.compare

import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.TagComparisonRow
import java.time.YearMonth

val COFFEE = Tag(21, "Coffee", "#A2845E", "Food", false)
val SNACKS = Tag(22, "Snacks", "#FF9500", "Food", false)
val EATING_OUT = Tag(23, "Eating Out", "#FF3B30", "Food", false)
val GRAB = Tag(24, "Grab", "#34C759", "Transport", false)
val GROCERIES = Tag(25, "Groceries", "#30B0C7", "Food", false)
val INTERNET = Tag(26, "Internet", "#5856D6", "Bills", false)
val GIFTS = Tag(27, "Birthday gifts for the whole family", "#FF2D55", "Giving", false)
val COMPARE_TAGS = listOf(COFFEE, SNACKS, EATING_OUT, GRAB, GROCERIES, INTERNET, GIFTS)

val SAMPLE_MONTHS: List<YearMonth> = (5L downTo 0L).map { YearMonth.parse("2026-11").minusMonths(it) }

private data class SampleRow(val total: Double, val count: Long, val values: List<Double>)

private val SAMPLE_ROWS =
    mapOf(
        COFFEE.id to SampleRow(4_200.0, 12, listOf(600.0, 650.0, 700.0, 720.0, 760.0, 770.0)),
        SNACKS.id to SampleRow(2_150.0, 9, listOf(300.0, 420.0, 280.0, 390.0, 360.0, 400.0)),
        EATING_OUT.id to SampleRow(9_870.5, 7, listOf(1_200.0, 2_400.0, 900.0, 1_870.5, 1_500.0, 2_000.0)),
        GRAB.id to SampleRow(3_310.0, 22, listOf(500.0, 560.0, 610.0, 540.0, 520.0, 580.0)),
        GROCERIES.id to SampleRow(14_400.0, 18, listOf(2_300.0, 2_500.0, 2_350.0, 2_450.0, 2_400.0, 2_400.0)),
        INTERNET.id to SampleRow(10_794.0, 6, listOf(1_799.0, 1_799.0, 1_799.0, 1_799.0, 1_799.0, 1_799.0)),
        GIFTS.id to SampleRow(12_345.75, 3, listOf(0.0, 0.0, 2_345.75, 0.0, 0.0, 10_000.0)),
    )

const val SAMPLE_GRAND_TOTAL = 40_000.0

fun sampleComparison(tagIds: List<Long>, months: List<YearMonth> = SAMPLE_MONTHS): TagComparison {
    val byId = COMPARE_TAGS.associateBy { it.id }
    return TagComparison(
        months = months,
        rows =
        tagIds.mapNotNull { id ->
            val tag = byId[id] ?: return@mapNotNull null
            val row = SAMPLE_ROWS.getValue(id)
            TagComparisonRow(
                tagId = id,
                name = tag.name,
                color = tag.color,
                total = row.total,
                count = row.count,
                average = row.total / row.count,
                share = row.total / SAMPLE_GRAND_TOTAL * CompareConstants.PERCENT,
                values = row.values.takeLast(months.size),
            )
        },
        grandTotal = SAMPLE_GRAND_TOTAL,
    )
}
