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
}
