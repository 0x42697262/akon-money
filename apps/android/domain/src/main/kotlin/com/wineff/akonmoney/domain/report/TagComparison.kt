package com.wineff.akonmoney.domain.report

import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import java.time.YearMonth

data class TagComparisonRow(
    val tagId: Long,
    val name: String,
    val color: String,
    val totalMinor: Long,
    val count: Long,
    val averageMinor: Long,
    val share: Double,
    val valuesMinor: List<Long>,
)

data class TagComparison(val months: List<YearMonth>, val rows: List<TagComparisonRow>, val grandTotalMinor: Long) {
    companion object {
        val EMPTY = TagComparison(emptyList(), emptyList(), 0L)
    }
}

data class CompareSelection(val tagIds: List<Long> = emptyList(), val period: InsightsPeriod = DEFAULT_PERIOD) {
    companion object {
        val DEFAULT_PERIOD = InsightsPeriod(InsightsRange.All)
    }
}
