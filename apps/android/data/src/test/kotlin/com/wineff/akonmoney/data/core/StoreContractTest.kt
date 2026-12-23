package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.TEST_CURRENCIES
import com.wineff.akonmoney.data.expense.ExpenseRepositoryImpl
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.income.IncomeRepositoryImpl
import com.wineff.akonmoney.data.report.toDomain
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.ffi.DaySummaryOut
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.HighlightOut
import com.wineff.akonmoney.ffi.IncomeStepInput
import com.wineff.akonmoney.ffi.LifestyleInflationOut
import com.wineff.akonmoney.ffi.MonthCurveOut
import com.wineff.akonmoney.ffi.NewExpenseInput
import com.wineff.akonmoney.ffi.OverviewOut
import com.wineff.akonmoney.ffi.StoredRateOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private fun record(
    rateSource: String,
    rateDate: String = "2026-11-15",
    spentAt: String = "2026-11-14T17:30:00Z",
    spentOn: String = "2026-11-15",
) = ExpenseRecordOut(
    id = 7,
    amountMinor = 2_000,
    currencyCode = "USD",
    currencyExponent = 2,
    notes = "Coffee",
    spentAt = spentAt,
    spentOn = spentOn,
    createdAt = "c",
    updatedAt = "u",
    tags = listOf(),
    amountDisplay = "$20.00",
    mainAmountMinor = 127_626,
    mainCurrencyCode = "PHP",
    mainAmountDisplay = "₱1,276.26",
    exchangeRate = "63.813",
    rateSource = rateSource,
    rateDate = rateDate,
)

private fun curve(month: String) = MonthCurveOut(
    month = month,
    daysInMonth = 30,
    elapsedDays = 30,
    isCurrent = false,
    daily = listOf(),
    cumulative = listOf(),
    totalMinor = 0,
    normal = null,
    lastMonth = listOf(),
    projection = listOf(),
    projectedTotalMinor = null,
    changeVsNormal = null,
    perDayMinor = 0,
    medianDayMinor = 0,
    biggestDayMinor = 0,
    biggestDay = null,
)

private val table = CurrencyTable(TEST_CURRENCIES.map { it.toDomain() })

class StoreContractTest {
    @Test
    fun `an unknown rate origin is a storage error and never reads as manual`() {
        assertEquals(RateOrigin.Ecb, RateOriginCodes.parse(" ECB "))
        assertEquals(RateOrigin.Manual, RateOriginCodes.parse("manual"))
        listOf("frankfurter", "", "manual-ish").forEach { code ->
            assertFailsWith<DomainError.Storage>(code) { RateOriginCodes.parse(code) }
            assertFailsWith<DomainError.Storage>(code) { record(code).toDomain(table) }
        }
        assertFailsWith<DomainError.Storage> {
            StoredRateOut("USD", "PHP", "2026-11-15", "63.8", "frankfurter").toDomain()
        }
    }

    @Test
    fun `undo of an expense with an unknown rate origin fails instead of restoring it as manual`() = runTest {
        val restored = mutableListOf<NewExpenseInput>()
        val store =
            object : FakeStore() {
                override fun deleteExpenses(ids: List<Long>, zoneId: String): List<ExpenseRecordOut> =
                    listOf(record("frankfurter"))

                override fun restoreExpenses(inputs: List<NewExpenseInput>, zoneId: String): List<ExpenseRecordOut> {
                    restored += inputs
                    return listOf()
                }
            }
        val expenses = ExpenseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        assertFailsWith<DomainError.Storage> { expenses.restoreMany(expenses.deleteMany(listOf(7))) }
        assertEquals(listOf(), restored)
    }

    @Test
    fun `an expense takes the local date the store computed instead of parsing spent_at`() {
        val expense = record("same", spentAt = "2026-11-14 10:00:00+08:00", spentOn = "2026-11-13").toDomain(table)

        assertEquals(LocalDate.parse("2026-11-13"), expense.spentOn)
        assertEquals("2026-11-14 10:00:00+08:00", expense.spentAt)
    }

    @Test
    fun `malformed dates and months from the store are storage errors`() {
        assertEquals(null, record("same", rateDate = "").toDomain(table).rateDate)
        val spaced = record("same", spentAt = "2026-11-14 10:00:00", spentOn = "2026-11-14").toDomain(table)
        assertEquals(LocalDate.parse("2026-11-14"), spaced.spentOn)
        val broken =
            listOf<() -> Any?>(
                { record("same", spentAt = "next tuesday", spentOn = "").toDomain(table) },
                { record("ecb", rateDate = "2026-02-30").toDomain(table) },
                { record("ecb", spentAt = "someday", spentOn = "").toDomain(table) },
                { record("ecb", spentOn = "2026-11-31").toDomain(table) },
                { DaySummaryOut("2026-11-31", 1, 1, 0, 0, 0).toDomain() },
                { StoredRateOut("USD", "PHP", "soon", "63.8", "ecb").toDomain() },
                { curve("2026-13").toDomain() },
                { OverviewOut("", "2026-11-30", 30, 0, 0, 0, listOf(), listOf()).toDomain() },
                {
                    val highlight = HighlightOut.BiggestDay("x", 100, 1)
                    OverviewOut("2026-11-01", "2026-11-30", 30, 0, 0, 0, listOf(), listOf(highlight)).toDomain()
                },
            )
        broken.forEachIndexed { index, call -> assertFailsWith<DomainError.Storage>("case $index") { call() } }
    }

    @Test
    fun `a stored instant that overflows the local date range is a storage error`() {
        val latest = record("ecb", spentAt = "+999999999-12-31T23:59:59-10:00", spentOn = "")
        assertFailsWith<DomainError.Storage> { latest.toDomain(table) }
        val earliest = record("ecb", spentAt = "-999999999-01-01T00:00:00+14:00", spentOn = "")
        assertFailsWith<DomainError.Storage> { earliest.toDomain(table) }
    }

    @Test
    fun `a malformed month in the inflation report is a storage error`() = runTest {
        val store =
            object : FakeStore() {
                override fun lifestyleInflationSteps(
                    steps: List<IncomeStepInput>,
                    asOf: String,
                    zoneId: String,
                ): LifestyleInflationOut = LifestyleInflationOut.NotEnoughData("March", 12, 1, 1)
            }
        val income = IncomeRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        assertFailsWith<DomainError.Storage> { income.lifestyleInflation(LocalDate.parse("2026-04-02")).first() }
    }
}
