package com.wineff.akonmoney.ui.feature.home

import com.wineff.akonmoney.domain.preferences.Preferences
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

private val DAY = LocalDate.parse("2026-11-14")

class PendingRebaseTotalsTest {
    private val counted = expense(1, "2026-11-14", 10_000, "settled")
    private val pending = expense(2, "2026-11-14", 2_500, "in another main currency").copy(pendingRebase = true)

    @Test
    fun `today's total leaves out an expense still pending a rebase`() {
        assertEquals(todayTotal(listOf(counted), DAY, PHP), todayTotal(listOf(counted, pending), DAY, PHP))
    }

    @Test
    fun `the selected day's total leaves out an expense still pending a rebase`() {
        fun total(expenses: List<com.wineff.akonmoney.domain.model.Expense>) = calendarMonth(
            month = YearMonth.from(DAY),
            today = DAY,
            expenses = expenses,
            summaries = emptyList(),
            selectedDay = DAY,
            currency = PHP,
            zone = ZoneOffset.UTC,
            preferences = Preferences(),
        ).selectedTotal
        assertEquals(total(listOf(counted)), total(listOf(counted, pending)))
    }
}
