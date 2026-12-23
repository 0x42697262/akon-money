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

private data class SampleRow(val totalMinor: Long, val count: Long, val valuesMinor: List<Long>)

private val SAMPLE_ROWS =
    mapOf(
        COFFEE.id to SampleRow(420_000, 12, listOf(60_000, 65_000, 70_000, 72_000, 76_000, 77_000)),
        SNACKS.id to SampleRow(215_000, 9, listOf(30_000, 42_000, 28_000, 39_000, 36_000, 40_000)),
        EATING_OUT.id to SampleRow(987_050, 7, listOf(120_000, 240_000, 90_000, 187_050, 150_000, 200_000)),
        GRAB.id to SampleRow(331_000, 22, listOf(50_000, 56_000, 61_000, 54_000, 52_000, 58_000)),
        GROCERIES.id to SampleRow(1_440_000, 18, listOf(230_000, 250_000, 235_000, 245_000, 240_000, 240_000)),
        INTERNET.id to SampleRow(1_079_400, 6, listOf(179_900, 179_900, 179_900, 179_900, 179_900, 179_900)),
        GIFTS.id to SampleRow(1_234_575, 3, listOf(0, 0, 234_575, 0, 0, 1_000_000)),
    )

const val SAMPLE_GRAND_TOTAL_MINOR = 4_000_000L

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
                totalMinor = row.totalMinor,
                count = row.count,
                averageMinor = row.totalMinor / row.count,
                share = row.totalMinor.toDouble() / SAMPLE_GRAND_TOTAL_MINOR * CompareConstants.PERCENT,
                valuesMinor = row.valuesMinor.takeLast(months.size),
            )
        },
        grandTotalMinor = SAMPLE_GRAND_TOTAL_MINOR,
    )
}
