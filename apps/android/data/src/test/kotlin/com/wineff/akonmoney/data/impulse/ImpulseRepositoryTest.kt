package com.wineff.akonmoney.data.impulse

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseMonth
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseRules
import com.wineff.akonmoney.domain.report.ImpulseTag
import com.wineff.akonmoney.domain.report.ImpulseTimeCell
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.domain.report.ImpulseWeekdayTotal
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.ImpulseDayPartOut
import com.wineff.akonmoney.ffi.ImpulseMonthOut
import com.wineff.akonmoney.ffi.ImpulseOptionsInput
import com.wineff.akonmoney.ffi.ImpulseOut
import com.wineff.akonmoney.ffi.ImpulseRulesOut
import com.wineff.akonmoney.ffi.ImpulseTagOut
import com.wineff.akonmoney.ffi.ImpulseTimeCellOut
import com.wineff.akonmoney.ffi.ImpulseTrendOut
import com.wineff.akonmoney.ffi.ImpulseWeekdayTotalOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private data class ImpulseCall(val from: String, val to: String, val options: ImpulseOptionsInput, val zone: String)

private class ImpulseStore(val out: ImpulseOut?) : FakeStore() {
    val calls = mutableListOf<ImpulseCall>()

    override fun impulse(from: String, to: String, options: ImpulseOptionsInput, zoneId: String): ImpulseOut {
        calls += ImpulseCall(from, to, options, zoneId)
        return out ?: throw FfiException.Validation(FfiErrorCode.AmountNotPositive, "amount must be greater than 0")
    }
}

private val sample =
    ImpulseOut(
        rules = ImpulseRulesOut(35.0, 5_000, 5_000, 100_000, 10_000, 1.0, listOf(6u, 12u, 18u)),
        thresholdMinor = 20_000,
        autoThresholdMinor = 15_000,
        tagIds = listOf(3, 10),
        defaultTagIds = listOf(2, 3),
        usesDefaultTags = false,
        historyCount = 300,
        transactionCount = 49,
        current = ImpulseMonthOut("2026-11", 20, 49, 190_260, 40.8),
        previous = ImpulseMonthOut("2026-10", 18, 46, 170_000, 39.1),
        trend = ImpulseTrendOut.UP,
        trendDeltaPts = 1.7,
        trendPoints = 2,
        averageMinor = 9_513,
        topTags = listOf(ImpulseTagOut(3, "Snacks", "#FF9500", 6, 28_800)),
        months = listOf(ImpulseMonthOut("2026-11", 20, 49, 190_260, 40.8)),
        weekdays = listOf(ImpulseWeekdayTotalOut(6u, 2, 3_000)),
        heat = listOf(ImpulseTimeCellOut(7u, ImpulseDayPartOut.EVENING, 1, 1_500)),
        periodCount = 20,
        periodTotalMinor = 190_260,
        untimedCount = 2,
    )

class ImpulseRepositoryTest {
    @Test
    fun `the report asks the store for the period, options and device zone and maps every field`() = runTest {
        val store = ImpulseStore(sample)
        val repository = ImpulseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val range = DateRange(LocalDate.parse("2026-06-01"), LocalDate.parse("2026-11-15"))
        val report = repository.report(range, ImpulseOptions(20_000, listOf(3, 10))).first()

        assertEquals(
            listOf(ImpulseCall("2026-06-01", "2026-11-15", ImpulseOptionsInput(20_000, listOf(3, 10)), "Asia/Manila")),
            store.calls,
        )
        assertEquals(ImpulseRules(35.0, 5_000, 5_000, 100_000, 10_000, 1.0, listOf(6, 12, 18)), report.rules)
        assertEquals(
            listOf(20_000L, 15_000L, 9_513L),
            listOf(report.thresholdMinor, report.autoThresholdMinor, report.averageMinor),
        )
        assertEquals(listOf(3L, 10L) to listOf(2L, 3L), report.tagIds to report.defaultTagIds)
        assertEquals(false, report.usesDefaultTags)
        assertEquals(
            listOf(300, 49, 20, 2),
            listOf(report.historyCount, report.transactionCount, report.periodCount, report.untimedCount),
        )
        assertEquals(ImpulseMonth(YearMonth.of(2026, 11), 20, 49, 190_260, 40.8), report.current)
        assertEquals(YearMonth.of(2026, 10), report.previous?.month)
        assertEquals(Triple(ImpulseTrend.Up, 1.7, 2), Triple(report.trend, report.trendDeltaPts, report.trendPoints))
        assertEquals(listOf(ImpulseTag(3, "Snacks", "#FF9500", 6, 28_800)), report.topTags)
        assertEquals(listOf(ImpulseWeekdayTotal(DayOfWeek.SATURDAY, 2, 3_000)), report.weekdays)
        assertEquals(listOf(ImpulseTimeCell(DayOfWeek.SUNDAY, ImpulseDayPart.Evening, 1, 1_500)), report.heat)
        assertEquals(190_260L, report.periodTotalMinor)
        assertEquals(1, report.months.size)
    }

    @Test
    fun `an open period sends empty bounds and no saved tags send null for the default names`() = runTest {
        val store = ImpulseStore(sample.copy(current = null, previous = null, trend = ImpulseTrendOut.NO_EARLIER))
        val repository = ImpulseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val report = repository.report(DateRange(), ImpulseOptions()).first()
        assertEquals(listOf("" to ""), store.calls.map { it.from to it.to })
        assertEquals(ImpulseOptionsInput(null, null), store.calls.single().options)
        assertEquals(Triple(null, null, ImpulseTrend.NoEarlier), Triple(report.current, report.previous, report.trend))
    }

    @Test
    fun `a refused amount reaches the screen as its error code`() = runTest {
        val repository = ImpulseRepositoryImpl(fakeRunner(ImpulseStore(null), StandardTestDispatcher(testScheduler)))
        val error =
            assertFailsWith<DomainError> { repository.report(DateRange(), ImpulseOptions(thresholdMinor = 0)).first() }
        assertEquals(ErrorCode.AmountNotPositive, error.code)
    }
}
