package com.wineff.akonmoney.ui.feature.insights.compare

import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.TagComparisonRow
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val PESO = CurrencyFormat("₱", 2)
private val TODAY = LocalDate.parse("2026-11-14")

class CompareMappersTest {
    @Test
    fun `the entry names the saved tags in their picked order`() {
        assertEquals(
            CompareSummary.Ready(listOf("Coffee", "Snacks", "Eating Out")),
            compareSummary(CompareSelection(listOf(COFFEE.id, SNACKS.id, EATING_OUT.id)), COMPARE_TAGS),
        )
    }

    @Test
    fun `the entry asks for tags when fewer than two still exist`() {
        assertEquals(CompareSummary.Empty, compareSummary(CompareSelection(), COMPARE_TAGS))
        assertEquals(CompareSummary.Empty, compareSummary(CompareSelection(listOf(COFFEE.id, 99L)), COMPARE_TAGS))
    }

    @Test
    fun `all time is unbounded and the other periods resolve like Insights`() {
        assertEquals(DateRange(), compareRange(InsightsPeriod(InsightsRange.All), TODAY))
        assertEquals(
            DateRange(LocalDate.parse("2026-10-01"), LocalDate.parse("2026-10-31")),
            compareRange(InsightsPeriod(InsightsRange.LastMonth), TODAY),
        )
    }

    @Test
    fun `rows keep every digit, rank by total and cap the share bar`() {
        val rows = compareRows(sampleComparison(listOf(COFFEE.id, GIFTS.id, SNACKS.id)), COMPARE_TAGS, PESO)

        assertEquals(listOf(GIFTS, COFFEE, SNACKS), rows.map { it.tag })
        assertEquals("₱12,346", rows[0].total)
        assertEquals("31%", rows[0].share)
        assertEquals(12, rows[1].count)
        assertEquals("₱350", rows[1].average)

        val whole =
            TagComparisonRow(COFFEE.id, "Coffee", "#A2845E", 123_456_700L, 1, 123_456_700L, 140.0, listOf(100L))
        val capped = compareRows(TagComparison(SAMPLE_MONTHS.take(1), listOf(whole), 100L), COMPARE_TAGS, PESO).single()
        assertEquals("₱1,234,567", capped.total)
        assertEquals("140%", capped.share)
        assertEquals(1f, capped.shareFraction)
    }

    @Test
    fun `a renamed or deleted tag keeps the engine's name and color`() {
        val rows = compareRows(sampleComparison(listOf(COFFEE.id, SNACKS.id)), listOf(SNACKS), PESO)
        assertEquals("Coffee", rows.first { it.tag.id == COFFEE.id }.tag.name)
    }

    @Test
    fun `no comparison has no trend`() {
        assertNull(compareTrend(TagComparison.EMPTY, COMPARE_TAGS, PESO))
    }
}
