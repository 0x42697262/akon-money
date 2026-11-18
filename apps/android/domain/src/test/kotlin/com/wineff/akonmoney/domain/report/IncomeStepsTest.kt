package com.wineff.akonmoney.domain.report

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

class IncomeStepsTest {
    private val jan = IncomeStep(YearMonth.parse("2024-01"), 4_000_000)
    private val mar = IncomeStep(YearMonth.parse("2026-03"), 5_200_000)
    private val steps = IncomeSteps(listOf(jan, mar), saved = true)

    @Test
    fun `newest step comes first in the list`() {
        assertEquals(listOf(mar, jan), steps.newestFirst)
    }

    @Test
    fun `adding a step keeps one step per month in month order`() {
        val june = IncomeStep(YearMonth.parse("2025-06"), 4_500_000)
        assertEquals(listOf(jan, june, mar), steps.with(june))
        val newMarch = mar.copy(amountMinor = 5_500_000)
        assertEquals(listOf(jan, newMarch), steps.with(newMarch))
    }

    @Test
    fun `editing a step can move it to another month`() {
        val moved = IncomeStep(YearMonth.parse("2026-04"), 5_200_000)
        assertEquals(listOf(jan, moved), steps.with(moved, replacing = mar.from))
    }

    @Test
    fun `deleting a step drops only that month`() {
        assertEquals(listOf(jan), steps.without(mar.from))
    }
}
