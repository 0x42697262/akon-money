package com.wineff.akonmoney.data.core

import com.wineff.akonmoney.data.FakeCore
import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.expense.ExpenseRepositoryImpl
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.ffi.DaySummaryOut
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals

private val MANILA_ZONE: ZoneId = ZoneId.of("Asia/Manila")
private val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
private val SPENT_ON_BY_ZONE = mapOf(MANILA_ZONE.id to "2026-11-15", NEW_YORK.id to "2026-11-14")

private class MovingZoneClock(private val now: Instant, var current: ZoneId) : Clock() {
    override fun getZone(): ZoneId = current

    override fun withZone(zone: ZoneId): Clock = MovingZoneClock(now, zone)

    override fun instant(): Instant = now
}

private class ZoneRecordingStore : FakeStore() {
    val zones = mutableListOf<String>()

    override fun getExpense(id: Long, zoneId: String): ExpenseRecordOut = ExpenseRecordOut(
        id = id,
        amountMinor = 2_000,
        currencyCode = "PHP",
        currencyExponent = 2,
        notes = "Coffee",
        spentAt = "2026-11-14T17:30:00Z",
        spentOn = SPENT_ON_BY_ZONE.getValue(zoneId),
        createdAt = "c",
        updatedAt = "u",
        tags = listOf(),
        amountDisplay = "₱20.00",
        mainAmountMinor = 2_000,
        mainCurrencyCode = "PHP",
        mainAmountDisplay = "₱20.00",
        exchangeRate = "1",
        rateSource = "same",
        rateDate = "",
    )

    override fun daySummaries(query: ExpenseQueryInput, zoneId: String): List<DaySummaryOut> {
        zones += zoneId
        return listOf()
    }
}

class SessionZoneTest {
    @Test
    fun `the data layer reads the clock zone again after the device zone changes`() = runTest {
        val clock = MovingZoneClock(Instant.parse("2026-11-15T04:00:00Z"), MANILA_ZONE)
        val store = ZoneRecordingStore()
        val expenses = ExpenseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), clock))

        assertEquals(LocalDate.parse("2026-11-15"), expenses.get(7).spentOn)
        expenses.daySummaries(ExpenseQuery()).first()
        clock.current = NEW_YORK
        assertEquals(LocalDate.parse("2026-11-14"), expenses.get(7).spentOn)
        expenses.daySummaries(ExpenseQuery()).first()

        assertEquals(listOf("Asia/Manila", "America/New_York"), store.zones)
    }

    @Test
    fun `a fixed-offset device zone reaches the store as its offset`() = runTest {
        val clock = MovingZoneClock(Instant.parse("2026-11-15T04:00:00Z"), ZoneId.of("GMT+08:00"))
        val store = ZoneRecordingStore()
        val expenses = ExpenseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), clock))

        expenses.daySummaries(ExpenseQuery()).first()
        clock.current = ZoneId.of("UTC")
        expenses.daySummaries(ExpenseQuery()).first()

        assertEquals(listOf("+08:00", "Z"), store.zones)
    }

    @Test
    fun `a zone the bundled tz database lacks reaches the store as its current offset`() = runTest {
        val clock = MovingZoneClock(Instant.parse("2026-11-15T04:00:00Z"), NEW_YORK)
        val store = ZoneRecordingStore()
        val core = FakeCore(store) { it != NEW_YORK.id }
        val runner = CoreRunner({ core }, StandardTestDispatcher(testScheduler), clock, {}, RecordingLog())
        val expenses = ExpenseRepositoryImpl(runner)

        expenses.daySummaries(ExpenseQuery()).first()
        clock.current = MANILA_ZONE
        expenses.daySummaries(ExpenseQuery()).first()

        assertEquals(listOf("-05:00", "Asia/Manila"), store.zones)
    }
}
