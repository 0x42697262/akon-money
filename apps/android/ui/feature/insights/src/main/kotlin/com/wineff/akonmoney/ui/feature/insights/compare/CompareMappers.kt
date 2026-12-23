package com.wineff.akonmoney.ui.feature.insights.compare

import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.TagComparisonRow
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatUnsignedPercent
import com.wineff.akonmoney.ui.core.format.minorUnit
import java.time.LocalDate

fun selectedTags(selection: CompareSelection, tags: List<Tag>): List<Tag> {
    val byId = tags.associateBy { it.id }
    return selection.tagIds.mapNotNull { byId[it] }
}

fun compareSummary(selection: CompareSelection, tags: List<Tag>): CompareSummary {
    val picked = selectedTags(selection, tags)
    return if (picked.size < CompareConstants.MIN_TAGS) {
        CompareSummary.Empty
    } else {
        CompareSummary.Ready(picked.map { it.name })
    }
}

fun compareRange(period: InsightsPeriod, today: LocalDate): DateRange =
    if (period.range == InsightsRange.All) DateRange() else period.resolve(today)

private fun ranked(comparison: TagComparison): List<TagComparisonRow> = comparison.rows.sortedByDescending {
    it.totalMinor
}

private fun tagOf(row: TagComparisonRow, byId: Map<Long, Tag>): Tag =
    byId[row.tagId] ?: Tag(row.tagId, row.name, row.color, "", isTransfer = false)

private fun shareText(share: Double): String = formatUnsignedPercent(share / CompareConstants.PERCENT)

fun compareRows(comparison: TagComparison, selected: List<Tag>, format: CurrencyFormat): List<CompareRowUi> {
    val byId = selected.associateBy { it.id }
    return ranked(comparison).map { row ->
        CompareRowUi(
            tag = tagOf(row, byId),
            total = formatMoney(row.totalMinor, format, FractionMode.Never),
            average = formatMoney(row.averageMinor, format, FractionMode.Never),
            count = row.count,
            share = shareText(row.share),
            shareFraction = (row.share / CompareConstants.PERCENT).toFloat().coerceIn(0f, 1f),
        )
    }
}

fun compareTrend(comparison: TagComparison, selected: List<Tag>, format: CurrencyFormat): CompareTrendUi? {
    if (comparison.months.size < CompareConstants.MIN_TREND_MONTHS || comparison.rows.isEmpty()) return null
    val byId = selected.associateBy { it.id }
    return CompareTrendUi(
        months = comparison.months,
        series =
        ranked(comparison).map { row ->
            TrendSeriesUi(
                tag = tagOf(row, byId),
                values = row.valuesMinor.map { it.toDouble() },
                texts = row.valuesMinor.map { formatMoney(it, format, FractionMode.Never) },
            )
        },
        axisUnit = minorUnit(format.exponent),
    )
}
