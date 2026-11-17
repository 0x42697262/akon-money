package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.model.DateRange
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class InsightsPeriodTest {
    private val today = LocalDate.parse("2026-11-15")

    private fun range(from: String, to: String) = DateRange(LocalDate.parse(from), LocalDate.parse(to))

    @Test
    fun `each preset resolves to whole months ending today or at month end`() {
        assertEquals(range("2026-11-01", "2026-11-30"), InsightsPeriod(InsightsRange.ThisMonth).resolve(today))
        assertEquals(range("2026-10-01", "2026-10-31"), InsightsPeriod(InsightsRange.LastMonth).resolve(today))
        assertEquals(range("2026-09-01", "2026-11-15"), InsightsPeriod(InsightsRange.ThreeMonths).resolve(today))
        assertEquals(range("2025-12-01", "2026-11-15"), InsightsPeriod(InsightsRange.TwelveMonths).resolve(today))
    }

    @Test
    fun `a custom range keeps its dates and falls back to this month when incomplete`() {
        val custom = InsightsPeriod(InsightsRange.Custom, LocalDate.parse("2026-01-10"), LocalDate.parse("2026-02-20"))
        assertEquals(range("2026-01-10", "2026-02-20"), custom.resolve(today))
        assertEquals(range("2026-11-01", "2026-11-30"), InsightsPeriod(InsightsRange.Custom).resolve(today))
    }

    @Test
    fun `all runs from the first expense to today and is today alone without expenses`() {
        val all = InsightsPeriod(InsightsRange.All)
        assertEquals(range("2024-03-07", "2026-11-15"), all.resolve(today, LocalDate.parse("2024-03-07")))
        assertEquals(range("2026-11-15", "2026-11-15"), all.resolve(today))
        assertEquals(range("2026-11-15", "2026-11-15"), all.resolve(today, LocalDate.parse("2027-01-01")))
    }

    @Test
    fun `all is the first choice and this month stays the default`() {
        assertEquals(InsightsRange.All, InsightsRange.entries.first())
        assertEquals(
            listOf("All", "ThisMonth", "LastMonth", "ThreeMonths", "TwelveMonths", "Custom"),
            InsightsRange.entries.map { it.name },
        )
        assertEquals(InsightsRange.ThisMonth, InsightsPeriod().range)
    }
}
