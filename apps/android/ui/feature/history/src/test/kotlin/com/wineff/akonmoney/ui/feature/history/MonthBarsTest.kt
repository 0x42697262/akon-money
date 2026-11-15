package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val PESO = CurrencyFormat("₱", 2)
private val NOVEMBER_END = LocalDate.of(2026, 11, 30)

private fun day(dayOfMonth: Int) = LocalDate.of(2026, 11, dayOfMonth)

class MonthBarsTest {
    private val days =
        listOf(
            DaySummary(day(1), 1_500_000, 1, 0, recurringMinor = 1_500_000),
            DaySummary(day(2), 20_000, 2, 0),
            DaySummary(day(3), 25_000, 1, 0),
            DaySummary(day(4), 270_000, 2, 0, recurringMinor = 250_000),
            DaySummary(day(5), 0, 0, 1, transferMinor = 300_000),
            DaySummary(day(6), 80_000, 3, 0),
            DaySummary(day(7), 0, 0, 1, transferMinor = 3_000_000),
        )

    private fun bars() = monthCards(days, NOVEMBER_END, PESO).single().bars.associateBy { it.date.dayOfMonth }

    @Test
    fun `recurring bills are grey and never mark the day as unusual`() {
        val rent = bars().getValue(1)
        assertFalse(rent.isHigh)
        assertEquals(1f, rent.fraction)
        assertEquals(1f, rent.mutedFraction)
        val power = bars().getValue(4)
        assertFalse(power.isHigh)
        assertEquals(1f, power.fraction)
        assertEquals(0.75f, power.mutedFraction)
    }

    @Test
    fun `everyday spending sets the scale and grey fills up to the top`() {
        val bars = bars()
        assertEquals(1f, bars.getValue(6).fraction)
        assertEquals(0f, bars.getValue(6).mutedFraction)
        assertEquals(0.25f, bars.getValue(2).fraction)
        assertEquals(0f, bars.getValue(30).fraction)
    }

    @Test
    fun `transfers are grey and never unusual`() {
        listOf(5, 7).map { bars().getValue(it) }.forEach { transfer ->
            assertFalse(transfer.isHigh)
            assertEquals(1f, transfer.fraction)
            assertEquals(1f, transfer.mutedFraction)
        }
    }

    @Test
    fun `red marks only days whose everyday spending is unusual`() {
        val bars = bars()
        assertTrue(bars.getValue(6).isHigh)
        assertEquals(listOf(6), bars.values.filter { it.isHigh }.map { it.date.dayOfMonth })
        assertEquals(0f, bars.getValue(2).mutedFraction)
    }

    @Test
    fun `month totals still count recurring bills but not transfers`() {
        assertEquals("₱18,950", monthCards(days, NOVEMBER_END, PESO).single().total)
    }
}
