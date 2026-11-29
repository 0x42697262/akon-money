package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val PESO = CurrencyFormat("₱", 2)
private val TODAY = LocalDate.of(2026, 11, 17)
private val NOVEMBER = YearMonth.of(2026, 11)
private val OCTOBER = YearMonth.of(2026, 10)
private const val PROJECTED = 5_890_000L
private const val ABOVE = 0.18
private const val BELOW = -0.05

class MonthCurveCardTest {
    private val days =
        listOf(
            DaySummary(TODAY, 2_964_000, 9, 0),
            DaySummary(OCTOBER.atDay(5), 4_467_800, 93, 0),
        )

    private fun current() = sampleCurve(NOVEMBER, List(17) { 174_353L }, TODAY, normalDaily = 160_000, change = ABOVE)
        .copy(
            projectedTotalMinor = PROJECTED,
            perDayMinor = 197_600,
            medianDayMinor = 112_000,
            biggestDayMinor = 648_000,
        )

    @Test
    fun `the chip compares with the normal month instead of last month`() {
        val past = sampleCurve(OCTOBER, List(31) { 144_123L }, TODAY, normalDaily = 150_000, change = BELOW)
        val cards = monthCards(days, TODAY, PESO, curves = listOf(current(), past))

        assertEquals("+18%", cards[0].change)
        assertEquals(Trend.Up, cards[0].trend)
        assertEquals("−5%", cards[1].change)
        assertEquals(Trend.Down, cards[1].trend)
    }

    @Test
    fun `the current month carries its curve, projection and stats`() {
        val card = monthCards(days, TODAY, PESO, curves = listOf(current())).first()
        val curve = requireNotNull(card.curve)

        assertEquals(17, curve.cumulative.size)
        assertEquals(30, curve.median.size)
        assertEquals(30, curve.low.size)
        assertEquals(30, curve.high.size)
        assertEquals("₱58,900", curve.projectedTotal)
        assertEquals("₱58.9k", curve.projectedShort)
        assertEquals("₱1,976", curve.perDay)
        assertEquals("₱1,120", curve.medianDay)
        assertEquals("₱6,480", curve.biggest)
        assertEquals("18%", curve.changePercent)
        assertEquals(TODAY, curve.lastDay)
    }

    @Test
    fun `without three months of history there is no band and no chip`() {
        val young = sampleCurve(NOVEMBER, List(17) { 1_000L }, TODAY)
        val card = monthCards(days, TODAY, PESO, curves = listOf(young)).first()

        assertNull(card.change)
        assertEquals(Trend.Flat, card.trend)
        val curve = requireNotNull(card.curve)
        assertEquals(emptyList(), curve.median)
        assertEquals(emptyList(), curve.low)
        assertNull(curve.changePercent)
        assertEquals("₱300", curve.projectedTotal)
    }

    @Test
    fun `a past month has no projection and ends on its last day`() {
        val past = sampleCurve(OCTOBER, List(31) { 1_000L }, TODAY, normalDaily = 1_000, change = 0.0)
        val card = monthCards(days, TODAY, PESO, curves = listOf(past)).last()
        val curve = requireNotNull(card.curve)

        assertNull(curve.projectedTotal)
        assertEquals(emptyList(), curve.projection)
        assertEquals(OCTOBER.atEndOfMonth(), curve.lastDay)
        assertEquals("0%", card.change)
        assertEquals(Trend.Flat, card.trend)
    }

    @Test
    fun `months without a curve keep their bars and no chip`() {
        val cards = monthCards(days, TODAY, PESO)

        assertNull(cards[0].curve)
        assertNull(cards[0].change)
        assertEquals(30, cards[0].bars.size)
    }
}
