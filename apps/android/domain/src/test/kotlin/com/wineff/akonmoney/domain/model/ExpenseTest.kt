package com.wineff.akonmoney.domain.model

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val PESO = Currency("PHP", "₱", 2, true)
private val FOOD = Tag(0, "Daily Food", "#F59E0B", "Food", false)
private val SAVINGS = Tag(72, "Savings", "#8E8E93", "Banking", true)
private val DAY = LocalDate.of(2026, 11, 14)

private fun expense(vararg tags: Tag) = Expense(
    id = 1,
    amountMinor = 18_900,
    currency = PESO,
    mainAmountMinor = 18_900,
    mainCurrency = PESO,
    exchangeRate = "1",
    rateSource = RateOrigin.Same,
    rateDate = null,
    notes = "Lunch",
    spentAt = "2026-11-14T12:00:00+08:00",
    spentOn = DAY,
    createdAt = "2026-11-14T12:00:00+08:00",
    updatedAt = "2026-11-14T12:00:00+08:00",
    tags = tags.toList(),
    amountDisplay = "₱189.00",
    mainAmountDisplay = "₱189.00",
)

class ExpenseTest {
    @Test
    fun `an expense is spending unless any of its tags is a transfer`() {
        assertEquals(
            listOf(true, true, false, false),
            listOf(expense(), expense(FOOD), expense(SAVINGS), expense(FOOD, SAVINGS)).map { it.isSpending },
        )
    }
}
