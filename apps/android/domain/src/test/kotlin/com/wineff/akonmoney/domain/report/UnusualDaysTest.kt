package com.wineff.akonmoney.domain.report

import com.wineff.akonmoney.domain.model.DaySummary
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private fun nov(day: Int) = LocalDate.of(2026, 11, day)

private fun dec(day: Int) = LocalDate.of(2026, 12, day)

class UnusualDaysTest {
    private val november =
        mapOf(
            nov(1) to 100L,
            nov(2) to 100L,
            nov(3) to 120L,
            nov(4) to 130L,
            nov(5) to 450L,
            nov(6) to 500L,
            nov(7) to 0L,
            nov(8) to 300L,
        )

    @Test
    fun `default rule is three times the typical day with at most two per month`() {
        assertEquals(3.0, UnusualDayRule.DEFAULT.factor)
        assertEquals(2, UnusualDayRule.DEFAULT.maxPerMonth)
    }

    @Test
    fun `typical day is the median of the non-zero everyday days`() {
        assertEquals(120.0, UnusualDays.typical(listOf(100L, 0L, 120L, 300L, 0L)))
        assertEquals(110.0, UnusualDays.typical(listOf(100L, 120L)))
        assertEquals(0.0, UnusualDays.typical(listOf(0L, 0L)))
    }

    @Test
    fun `days at or above factor times the typical day are unusual`() {
        val marked = UnusualDays.mark(november, UnusualDayRule(factor = 3.0, maxPerMonth = 5))
        assertEquals(setOf(nov(5), nov(6)), marked)
    }

    @Test
    fun `only the largest qualifying days are kept per month`() {
        val marked = UnusualDays.mark(november, UnusualDayRule(factor = 2.0, maxPerMonth = 2))
        assertEquals(setOf(nov(5), nov(6)), marked)
        val one = UnusualDays.mark(november, UnusualDayRule(factor = 2.0, maxPerMonth = 1))
        assertEquals(setOf(nov(6)), one)
    }

    @Test
    fun `ties keep the earlier day`() {
        val days = mapOf(nov(1) to 10L, nov(2) to 10L, nov(3) to 10L, nov(4) to 90L, nov(5) to 90L)
        assertEquals(setOf(nov(4)), UnusualDays.mark(days, UnusualDayRule(factor = 3.0, maxPerMonth = 1)))
    }

    @Test
    fun `off marks nothing`() {
        assertTrue(UnusualDays.mark(november, UnusualDayRule.OFF).isEmpty())
        assertTrue(UnusualDays.mark(november, UnusualDayRule(factor = 2.0, maxPerMonth = 0)).isEmpty())
    }

    @Test
    fun `each month has its own typical day and its own limit`() {
        val days =
            november +
                mapOf(dec(1) to 1_000L, dec(2) to 1_000L, dec(3) to 1_100L, dec(4) to 2_000L, dec(5) to 3_300L)
        val marked = UnusualDays.mark(days, UnusualDayRule(factor = 3.0, maxPerMonth = 1))
        assertEquals(setOf(nov(6), dec(5)), marked)
    }

    @Test
    fun `a single spending day is never unusual against itself`() {
        assertTrue(UnusualDays.mark(mapOf(nov(3) to 500L), UnusualDayRule.DEFAULT).isEmpty())
    }

    @Test
    fun `everyday spending leaves out recurring bills and never goes below zero`() {
        assertEquals(150L, DaySummary(nov(1), 400, 2, 0, recurringMinor = 250).everydayMinor)
        assertEquals(0L, DaySummary(nov(1), 100, 1, 1, transferMinor = 900, recurringMinor = 300).everydayMinor)
    }

    @Test
    fun `summaries are marked by their everyday spending`() {
        val summaries =
            listOf(
                DaySummary(nov(1), 100, 1, 0),
                DaySummary(nov(2), 100, 1, 0),
                DaySummary(nov(3), 120, 1, 0),
                DaySummary(nov(4), 5_000, 1, 0, recurringMinor = 5_000),
                DaySummary(nov(5), 0, 0, 1, transferMinor = 9_000),
                DaySummary(nov(6), 400, 1, 0),
            )
        assertEquals(setOf(nov(6)), UnusualDays.markSummaries(summaries, UnusualDayRule.DEFAULT))
    }
}
