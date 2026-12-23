package com.wineff.akonmoney.ui.feature.insights.compare

import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private val PESO = CurrencyFormat("₱", 2)
private val YEN = CurrencyFormat("¥", 0)
private val DINAR = CurrencyFormat("KWD ", 3)
private val PICKED = listOf(COFFEE.id, GIFTS.id)

class CompareExponentTest {
    @Test
    fun `table rows follow a zero-decimal main currency`() {
        val rows = compareRows(sampleComparison(PICKED), COMPARE_TAGS, YEN)

        assertEquals(listOf("¥1,234,575", "¥420,000"), rows.map { it.total })
        assertEquals(listOf("¥411,525", "¥35,000"), rows.map { it.average })
    }

    @Test
    fun `table rows round a three-decimal main currency to whole units`() {
        val rows = compareRows(sampleComparison(PICKED), COMPARE_TAGS, DINAR)

        assertEquals(listOf("KWD 1,235", "KWD 420"), rows.map { it.total })
        assertEquals(listOf("KWD 412", "KWD 35"), rows.map { it.average })
        assertEquals("31%", rows.first().share)
    }

    @Test
    fun `trend tooltips follow the main currency and the axis divides by its minor unit`() {
        val yen = assertNotNull(compareTrend(sampleComparison(PICKED), COMPARE_TAGS, YEN))
        assertEquals("¥1,000,000", yen.series.first().texts.last())
        assertEquals(1L, yen.axisUnit)

        val dinar = assertNotNull(compareTrend(sampleComparison(PICKED), COMPARE_TAGS, DINAR))
        assertEquals("KWD 1,000", dinar.series.first().texts.last())
        assertEquals("KWD 235", dinar.series.first().texts[2])
        assertEquals(1_000L, dinar.axisUnit)

        assertEquals(100L, assertNotNull(compareTrend(sampleComparison(PICKED), COMPARE_TAGS, PESO)).axisUnit)
    }

    @Test
    fun `trend values plot the exact minor amounts`() {
        val trend = assertNotNull(compareTrend(sampleComparison(PICKED), COMPARE_TAGS, PESO))

        assertEquals(listOf(0.0, 0.0, 234_575.0, 0.0, 0.0, 1_000_000.0), trend.series.first().values)
    }
}
