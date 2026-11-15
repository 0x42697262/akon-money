package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.domain.model.AmountRange
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.ffi.RateInputRecord
import com.wineff.akonmoney.ffi.RateSourceInput
import com.wineff.akonmoney.ffi.SortInput
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val PHP = Currency("PHP", "₱", 2, true)
private val USD = Currency("USD", "$", 2, true)

private fun expense(currency: Currency, source: RateOrigin, rateDate: LocalDate?): Expense = Expense(
    id = 9,
    amountMinor = 2_000,
    currency = currency,
    mainAmountMinor = 127_626,
    mainCurrency = PHP,
    exchangeRate = if (currency == PHP) "1" else "63.813",
    rateSource = source,
    rateDate = rateDate,
    notes = "Coffee",
    spentAt = "2026-11-14T17:30:00.000Z",
    spentOn = LocalDate.parse("2026-11-15"),
    createdAt = "c",
    updatedAt = "u",
    tags = listOf(Tag(3, "Coffee", "#A2845E", "Food", false), Tag(0, "Daily Food", "#FF9500", "Food", false)),
    amountDisplay = "$20.00",
    mainAmountDisplay = "₱1,276.26",
)

class UndoInputTest {
    @Test
    fun `undo re-creates a foreign expense with its original rate and raw timestamp`() {
        val input = restoreInputOf(expense(USD, RateOrigin.EcbProvisional, LocalDate.parse("2026-11-15")))

        assertEquals(2_000, input.amountMinor)
        assertEquals("USD", input.currencyCode)
        assertEquals("2026-11-14T17:30:00.000Z", input.spentAt)
        assertEquals(listOf(3L, 0L), input.tagIds)
        assertEquals(RateInputRecord("63.813", RateSourceInput.ECB_PROVISIONAL, "2026-11-15"), input.rate)
    }

    @Test
    fun `undo of a main-currency expense sends no rate`() {
        val input = restoreInputOf(expense(PHP, RateOrigin.Same, null))

        assertEquals("PHP", input.currencyCode)
        assertEquals(null, input.rate)
    }

    @Test
    fun `queries map filters, dates and clamp the page size`() {
        val input =
            ExpenseQuery(
                search = "  ",
                tagFilters = mapOf(2L to TagFilterState.Exclude, 1L to TagFilterState.Include),
                range = DateRange(LocalDate.parse("2026-11-01"), null),
                sort = ExpenseSort.HighestAmount,
                page = -1,
                pageSize = 1_000,
            ).toInput()

        assertEquals(null, input.search)
        assertEquals(listOf(1L), input.tagIds)
        assertEquals(listOf(2L), input.excludeTagIds)
        assertEquals("2026-11-01", input.from)
        assertEquals(null, input.to)
        assertEquals(SortInput.HIGHEST_AMOUNT, input.sort)
        assertEquals(0L, input.page)
        assertEquals(200L, input.pageSize)
        assertEquals(null, input.minAmountMinor)
        assertEquals(null, input.maxAmountMinor)
    }

    @Test
    fun `amount ranges map to inclusive main-amount bounds`() {
        val input = ExpenseQuery(amount = AmountRange(minMinor = 10_000, maxMinor = 500_000)).toInput()

        assertEquals(10_000L, input.minAmountMinor)
        assertEquals(500_000L, input.maxAmountMinor)
    }
}
