package com.wineff.akonmoney.data.usual

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.ffi.PayeeTagModeInput
import com.wineff.akonmoney.ffi.UsualNextOut
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SYNC_APP_STATE = "../../../docs/sync-app-state.md"
private const val DISMISSALS_KEY = "akon-money:usually-next-dismissals:v1"
private val TODAY: LocalDate = LocalDate.of(2026, 11, 15)

class UsuallyNextRepositoryTest {
    private val fee =
        UsualNextOut(
            group = "00000000000000ab",
            member = "00000000000000cd",
            note = "Fee · InstaPay",
            amountMinor = 1_000,
            currencyCode = "USD",
            currencyExponent = 2u,
            tagIds = listOf(3, 4),
            count = 9u,
            withNote = "Transfer · Pag-IBIG MP2",
        )

    @Test
    fun `predictions ask the core for today in the device zone with the payee tag mode`() = runTest {
        val store = FakeStore()
        store.usualNext = listOf(fee)
        store.appState[PreferenceKeys.PAYEE_TAG_MODE] = "most-common-set"
        val repository = UsuallyNextRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val found = repository.predictions(TODAY).first()

        assertEquals(
            listOf(
                UsualNext(
                    group = "00000000000000ab",
                    member = "00000000000000cd",
                    note = "Fee · InstaPay",
                    amountMinor = 1_000,
                    currency = Currency("USD", "$", 2, onlineRates = true),
                    tagIds = listOf(3, 4),
                    count = 9,
                    withNote = "Transfer · Pag-IBIG MP2",
                ),
            ),
            found,
        )
        assertEquals(
            listOf(Triple("2026-11-15", "Asia/Manila", PayeeTagModeInput.MOST_COMMON_SET)),
            store.usualNextAsked,
        )
    }

    @Test
    fun `a dismissal passes the prediction's ids and today to the core`() = runTest {
        val store = FakeStore()
        store.usualNext = listOf(fee)
        val repository = UsuallyNextRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val found = repository.predictions(TODAY).first().single()

        repository.dismiss(found, TODAY)

        assertEquals(
            listOf(listOf("00000000000000ab", "00000000000000cd", "2026-11-15", "Asia/Manila")),
            store.usualNextDismissed,
        )
    }

    @Test
    fun `predictions recover after an error at the next change`() = runTest {
        val store = FakeStore()
        store.usualNext = listOf(fee)
        store.usualNextFailures = 1
        val repository = UsuallyNextRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val collected = async { repository.predictions(TODAY).take(2).toList() }
        advanceUntilIdle()

        repository.dismiss(UsualNext("g", "m", "", 0, Currency("PHP", "₱", 2, true), emptyList(), 0, ""), TODAY)

        assertEquals(
            listOf(emptyList(), listOf("Fee · InstaPay")),
            collected.await().map { found ->
                found.map { it.note }
            },
        )
    }

    @Test
    fun `the dismissals live under their own synced key`() {
        val row = File(SYNC_APP_STATE).readLines().single { "`$DISMISSALS_KEY`" in it }
        assertTrue(row.trimEnd().endsWith("| yes |"), row)
    }
}
