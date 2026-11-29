package com.wineff.akonmoney.domain.report

import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import java.time.YearMonth

data class TagComparisonRow(
    val tagId: Long,
    val name: String,
    val color: String,
    val total: Double,
    val count: Long,
    val average: Double,
    val share: Double,
    val values: List<Double>,
)

data class TagComparison(val months: List<YearMonth>, val rows: List<TagComparisonRow>, val grandTotal: Double) {
    companion object {
        val EMPTY = TagComparison(emptyList(), emptyList(), 0.0)
    }
}

data class CompareSelection(val tagIds: List<Long> = emptyList(), val period: InsightsPeriod = DEFAULT_PERIOD) {
    companion object {
        val DEFAULT_PERIOD = InsightsPeriod(InsightsRange.All)
    }
}
