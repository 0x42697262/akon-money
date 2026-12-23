package com.wineff.akonmoney.ui.feature.insights.projection

import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

private val YEN = CurrencyFormat("¥", 0)
private val DINAR = CurrencyFormat("KWD ", 3)
private val THIS_MONTH: YearMonth = YearMonth.parse("2026-11")

class ProjectionExponentTest {
    @Test
    fun `the next-month card and the entry follow a zero-decimal main currency`() {
        val next = assertNotNull(projectionUi(projectionData(), YEN, THIS_MONTH).next)

        assertEquals(listOf("¥2,948,050", "¥3,675,950", "¥3,312,000"), listOf(next.low, next.high, next.central))
        assertEquals(
            ProjectionSummary.Ready("¥2,948,050", "¥3,675,950", 2026, "¥36,500,000"),
            projectionSummary(projectionData(), YEN),
        )
    }

    @Test
    fun `the next-month card and the entry round a three-decimal main currency to whole units`() {
        val next = assertNotNull(projectionUi(projectionData(), DINAR, THIS_MONTH).next)

        assertEquals(listOf("KWD 2,948", "KWD 3,676", "KWD 3,312"), listOf(next.low, next.high, next.central))
        assertEquals(
            ProjectionSummary.Ready("KWD 2,948", "KWD 3,676", 2026, "KWD 36,500"),
            projectionSummary(projectionData(), DINAR),
        )
    }

    @Test
    fun `the year-end card and category rows follow the main currency exponent`() {
        val yen = yearEndUi(yearEnd(), YEN)
        assertEquals(
            listOf("¥36,500,000", "¥31,800,000", "¥30,000,000"),
            listOf(yen.projectedAnnual, yen.ytd, yen.priorYear),
        )
        assertEquals("¥10,530,000" to "¥8,100,000", yen.categories[0].projected to yen.categories[0].prior)

        val dinar = yearEndUi(yearEnd(), DINAR)
        assertEquals(
            listOf("KWD 36,500", "KWD 31,800", "KWD 30,000"),
            listOf(dinar.projectedAnnual, dinar.ytd, dinar.priorYear),
        )
        assertEquals("KWD 10,530" to "KWD 8,100", dinar.categories[0].projected to dinar.categories[0].prior)
        assertEquals("87%", dinar.spentPercent)
    }

    @Test
    fun `per-category projections follow the main currency exponent`() {
        assertEquals("¥1,100,000", projectionUi(projectionData(), YEN, THIS_MONTH).categories[0].projected)
        assertEquals("KWD 1,100", projectionUi(projectionData(), DINAR, THIS_MONTH).categories[0].projected)
    }
}
