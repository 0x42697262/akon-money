package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.data.FakeCore
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.clockAt
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.ffi.ExpensePageOut
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.NewExpenseInput
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.plus
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals

private const val TIMEOUT_MILLIS = 5_000L
private const val ROUNDS = 200

private class ListStore : FakeStore() {
    private val rows = linkedMapOf<Long, ExpenseRecordOut>()
    private var nextId = 1L

    @Synchronized
    fun add(notes: String): ExpenseRecordOut = record(nextId++, notes).also { rows[it.id] = it }

    @Synchronized
    override fun listExpenses(query: ExpenseQueryInput, zoneId: String): ExpensePageOut {
        Thread.sleep(1)
        val all = rows.values.sortedByDescending { it.id }
        val items = all.drop((query.page * query.pageSize).toInt()).take(query.pageSize.toInt())
        return ExpensePageOut(items, all.size.toLong(), query.page, query.pageSize)
    }

    @Synchronized
    override fun deleteExpenses(ids: List<Long>, zoneId: String): List<ExpenseRecordOut> =
        ids.mapNotNull { rows.remove(it) }

    @Synchronized
    override fun restoreExpenses(inputs: List<NewExpenseInput>, zoneId: String): List<ExpenseRecordOut> =
        inputs.map { add(it.notes) }

    private fun record(id: Long, notes: String) = ExpenseRecordOut(
        id = id,
        amountMinor = 100,
        currencyCode = "PHP",
        currencyExponent = 2,
        notes = notes,
        spentAt = "2026-11-14T12:00:00+08:00",
        spentOn = "2026-11-14",
        createdAt = "c",
        updatedAt = "u",
        tags = listOf(),
        amountDisplay = "₱1",
        mainAmountMinor = 100,
        mainCurrencyCode = "PHP",
        mainAmountDisplay = "₱1",
        exchangeRate = "1",
        rateSource = "same",
        rateDate = "",
    )
}

class RestoreSignalTest {
    @Test
    fun `an open expense list shows rows restored right after their delete`() = runBlocking {
        val store = ListStore()
        store.add("Lunch")
        store.add("Dinner")
        val runner =
            CoreRunner({ FakeCore(store) }, Dispatchers.IO, clockAt("2026-11-15T04:00:00Z"), {}, RecordingLog())
        val repository = ExpenseRepositoryImpl(runner)
        val seen = CopyOnWriteArrayList<List<Long>>()
        val job = repository.expenses(ExpenseQuery()).onEach { page -> seen += page.items.map { it.id } }
            .launchIn(this + Dispatchers.Default)
        repository.expenses(ExpenseQuery()).first()

        repeat(ROUNDS) {
            val newest = repository.expenses(ExpenseQuery()).first().items.first()
            val deleted = repository.deleteMany(listOf(newest.id))
            val restored = repository.restoreMany(deleted).single()
            withTimeout(TIMEOUT_MILLIS) {
                while (seen.lastOrNull()?.contains(restored.id) != true) delay(1)
            }
        }
        job.cancel()
        assertEquals(2, seen.last().size)
    }
}
