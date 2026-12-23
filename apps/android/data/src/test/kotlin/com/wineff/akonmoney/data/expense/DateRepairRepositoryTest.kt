package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.MANILA
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.UndatedExpense
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.TagOut
import com.wineff.akonmoney.ffi.UndatedExpenseOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private class UndatedStore : FakeStore() {
    val rows =
        mutableListOf(
            UndatedExpenseOut(
                4,
                "$10.00",
                "USD",
                "Taxi",
                "+12026-07-08",
                listOf(TagOut(3, "Coffee", "#A2845E", "Food", false)),
            ),
            UndatedExpenseOut(9, "₱5.00", "PHP", "", "", listOf()),
        )
    val calls = mutableListOf<Triple<Long, String, String>>()
    val listZones = mutableListOf<String>()

    override fun expensesNeedingDate(zoneId: String): List<UndatedExpenseOut> {
        listZones += zoneId
        return rows.toList()
    }

    override fun setSpentAt(id: Long, spentAt: String, zoneId: String): ExpenseRecordOut {
        calls += Triple(id, spentAt, zoneId)
        rows.removeAll { it.id == id }
        return ExpenseRecordOut(
            id = id,
            amountMinor = 1_000,
            currencyCode = "USD",
            currencyExponent = 2,
            notes = "Taxi",
            spentAt = spentAt,
            spentOn = spentAt,
            createdAt = "c",
            updatedAt = "u",
            tags = listOf(),
            amountDisplay = "$10.00",
            mainAmountMinor = 58_000,
            mainCurrencyCode = "PHP",
            mainAmountDisplay = "₱580.00",
            exchangeRate = "58",
            rateSource = "manual",
            rateDate = "2026-11-14",
        )
    }
}

class DateRepairRepositoryTest {
    @Test
    fun `rows that need a date keep the text they were saved with`() = runTest {
        val store = UndatedStore()
        val repository = DateRepairRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val rows = repository.expensesNeedingDate().first()

        assertEquals(listOf(MANILA.id), store.listZones)

        assertEquals(
            listOf(
                UndatedExpense(
                    id = 4,
                    amountDisplay = "$10.00",
                    currency = Currency("USD", "$", 2, true),
                    notes = "Taxi",
                    savedAs = "+12026-07-08",
                    tags = listOf(Tag(3, "Coffee", "#A2845E", "Food", false)),
                ),
                UndatedExpense(9, "₱5.00", Currency("PHP", "₱", 2, true), "", "", listOf()),
            ),
            rows,
        )
    }

    @Test
    fun `setting a date sends the picked day in the device zone and refreshes the list`() = runTest {
        val store = UndatedStore()
        val repository = DateRepairRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val seen = mutableListOf<List<Long>>()
        val collector = launch {
            repository.expensesNeedingDate().take(2).toList().forEach {
                seen +=
                    it.map { row -> row.id }
            }
        }
        testScheduler.advanceUntilIdle()

        repository.setDate(4, LocalDate.parse("2026-07-08"))
        collector.join()

        assertEquals(listOf(Triple(4L, "2026-07-08", MANILA.id)), store.calls)
        assertEquals(listOf(listOf(4L, 9L), listOf(9L)), seen)
    }
}
