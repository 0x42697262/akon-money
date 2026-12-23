package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.TEST_CURRENCIES
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.tag.TagRepositoryImpl
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.ffi.ErrorCode
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.InternalException
import com.wineff.akonmoney.ffi.NewTagInput
import com.wineff.akonmoney.ffi.TagOut
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs

class CoreRunnerTest {
    @Test
    fun `ffi errors map to domain errors with their detail`() {
        val refusal = FfiException.Validation(ErrorCode.AmountNotPositive, "amount must be positive")
        val validation = assertIs<DomainError.Validation>(refusal.toDomainError())
        assertEquals("amount must be positive", validation.message)
        assertIs<DomainError.NotFound>(FfiException.NotFound(ErrorCode.NotFound, "not found").toDomainError())
        val disk = FfiException.Storage(ErrorCode.StorageFailed, "disk")
        assertEquals("disk", assertIs<DomainError.Storage>(disk.toDomainError()).message)
        assertIs<DomainError.Storage>(IOException("gone").toDomainError())
    }

    @Test
    fun `a panic inside the store is a storage error, not a raw InternalException`() = runTest {
        val panicking =
            object : FakeStore() {
                override fun deleteTag(id: Long) = throw InternalException("store panicked")
            }
        val tags = TagRepositoryImpl(fakeRunner(panicking, StandardTestDispatcher(testScheduler)))

        assertFailsWith<DomainError.Storage> { tags.delete(1) }
    }

    @Test
    fun `calls through the runner surface domain errors`() = runTest {
        val failing =
            object : FakeStore() {
                override fun deleteTag(id: Long) = throw FfiException.NotFound(ErrorCode.NotFound, "not found")
            }
        val tags = TagRepositoryImpl(fakeRunner(failing, StandardTestDispatcher(testScheduler)))

        assertFailsWith<DomainError.NotFound> { tags.delete(1) }
    }

    @Test
    fun `queries re-run after each successful write and not after a failed one`() = runTest {
        val stored = mutableListOf(TagOut(0, "Daily Food", "#FF9500", "Food", false))
        var listCalls = 0
        val store =
            object : FakeStore() {
                override fun listTags(): List<TagOut> {
                    listCalls += 1
                    return stored.toList()
                }

                override fun createTag(input: NewTagInput): TagOut {
                    if (input.name.isBlank()) throw FfiException.Validation(ErrorCode.TagNameRequired, "name required")
                    return TagOut(stored.size.toLong(), input.name, input.color, input.category, input.isTransfer)
                        .also { stored += it }
                }
            }
        val tags = TagRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val seen = mutableListOf<List<String>>()
        tags.tags().onEach { list -> seen += list.map { it.name } }.launchIn(backgroundScope)
        runCurrent()

        tags.create(TagDraft("Coffee", "#A2845E", "Food", false))
        runCurrent()
        assertFailsWith<DomainError.Validation> {
            tags.create(TagDraft(" ", "#A2845E", "Food", false))
        }
        runCurrent()

        assertEquals(listOf(listOf("Daily Food"), listOf("Daily Food", "Coffee")), seen)
        assertEquals(2, listCalls)
    }

    @Test
    fun `expense records map currencies, rate fields and the local day`() {
        val record =
            ExpenseRecordOut(
                id = 7,
                amountMinor = 2_000,
                currencyCode = "USD",
                currencyExponent = 2,
                notes = "Coffee",
                spentAt = "2026-11-14T17:30:00.000Z",
                spentOn = "2026-11-15",
                createdAt = "c",
                updatedAt = "u",
                tags = listOf(),
                amountDisplay = "$20.00",
                mainAmountMinor = 127_626,
                mainCurrencyCode = "PHP",
                mainAmountDisplay = "₱1,276.26",
                exchangeRate = "63.813",
                rateSource = "ecb_provisional",
                rateDate = "2026-11-15",
            )

        val table = CurrencyTable(TEST_CURRENCIES.map { it.toDomain() })
        val expense = record.toDomain(table)

        assertEquals("$", expense.currency.symbol)
        assertEquals("₱", expense.mainCurrency.symbol)
        assertEquals(RateOrigin.EcbProvisional, expense.rateSource)
        assertEquals(LocalDate.parse("2026-11-15"), expense.rateDate)
        assertEquals(LocalDate.parse("2026-11-15"), expense.spentOn)
        assertEquals(true, expense.isForeign)
        assertEquals(
            LocalDate.parse("2026-11-14"),
            record.copy(spentAt = "2026-11-14", spentOn = "2026-11-14").toDomain(table).spentOn,
        )
    }
}
