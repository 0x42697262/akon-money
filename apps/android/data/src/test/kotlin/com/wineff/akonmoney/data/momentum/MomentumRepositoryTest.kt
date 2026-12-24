package com.wineff.akonmoney.data.momentum

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.MomentumBin
import com.wineff.akonmoney.domain.report.MomentumCategoryAverage
import com.wineff.akonmoney.domain.report.MomentumDay
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumOtherBuy
import com.wineff.akonmoney.domain.report.MomentumRules
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.MomentumBinOut
import com.wineff.akonmoney.ffi.MomentumCategoryAverageOut
import com.wineff.akonmoney.ffi.MomentumDayOut
import com.wineff.akonmoney.ffi.MomentumOptionsInput
import com.wineff.akonmoney.ffi.MomentumOtherBuyOut
import com.wineff.akonmoney.ffi.MomentumOut
import com.wineff.akonmoney.ffi.MomentumPurchaseOut
import com.wineff.akonmoney.ffi.MomentumRulesOut
import com.wineff.akonmoney.ffi.MomentumVerdictOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private data class MomentumCall(val from: String, val to: String, val options: MomentumOptionsInput, val zone: String)

private class MomentumStore(val out: MomentumOut?) : FakeStore() {
    val calls = mutableListOf<MomentumCall>()

    override fun momentum(from: String, to: String, options: MomentumOptionsInput, zoneId: String): MomentumOut {
        calls += MomentumCall(from, to, options, zoneId)
        return out ?: throw FfiException.Validation(FfiErrorCode.AmountNotPositive, "amount must be greater than 0")
    }
}

private fun day(date: String, total: Long, other: Long = 0, future: Boolean = false) =
    MomentumDayOut(date, total, other, future)

private val sample =
    MomentumOut(
        rules = MomentumRulesOut(250_000, 15.0, 1.2, 0.8, 5, 6),
        verdict = MomentumVerdictOut.BUSIER,
        averageRatio = 1.25,
        changePct = 25.0,
        thresholdMinor = 300_000,
        autoThresholdMinor = 200_000,
        normalWeekMinor = 70_000,
        normalDayMinor = 10_000,
        transactionCount = 40,
        countedCount = 4,
        stillCountingCount = 1,
        events =
        listOf(
            MomentumPurchaseOut(
                id = 9,
                date = "2026-11-10",
                amountMinor = 500_000,
                tagId = 2,
                category = "Gadgets",
                color = "#5856D6",
                tags = listOf("Gadgets", "Gift"),
                beforeTotalMinor = 60_000,
                afterTotalMinor = 20_000,
                baselineWeekMinor = 70_000,
                ratio = 0.2857,
                stillCounting = true,
                daysElapsed = 2,
                before = listOf(day("2026-11-09", 10_000)),
                after = listOf(day("2026-11-11", 5_000, other = 400_000), day("2026-11-13", 0, future = true)),
                others = listOf(MomentumOtherBuyOut(12, "2026-11-11", 400_000, null, "Uncategorized", "#8E8E93")),
                othersTotalMinor = 400_000,
            ),
        ),
        bins = listOf(MomentumBinOut(null, 0.5, 1), MomentumBinOut(2.0, null, 3)),
        byCategory = listOf(MomentumCategoryAverageOut(2, "Gadgets", "#5856D6", 4, 1.25)),
    )

class MomentumRepositoryTest {
    @Test
    fun `the report asks the store for the period, options and device zone and maps every field`() = runTest {
        val store = MomentumStore(sample)
        val repository = MomentumRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val range = DateRange(LocalDate.parse("2026-06-01"), LocalDate.parse("2026-11-15"))
        val report = repository.report(range, MomentumOptions(300_000, listOf(3, 10))).first()

        assertEquals(
            listOf(
                MomentumCall("2026-06-01", "2026-11-15", MomentumOptionsInput(300_000, listOf(3, 10)), "Asia/Manila"),
            ),
            store.calls,
        )
        assertEquals(MomentumVerdict.Busier, report.verdict)
        assertEquals(MomentumRules(250_000, 15.0, 1.2, 0.8, 5, 6), report.rules)
        assertEquals(
            listOf(300_000L, 200_000L, 70_000L, 10_000L),
            listOf(report.thresholdMinor, report.autoThresholdMinor, report.normalWeekMinor, report.normalDayMinor),
        )
        assertEquals(listOf(40, 4, 1), listOf(report.transactionCount, report.countedCount, report.stillCountingCount))
        val event = report.events.single()
        assertEquals(LocalDate.parse("2026-11-10"), event.date)
        assertEquals(listOf("Gadgets", "Gift"), event.tags)
        assertEquals(true to 2, event.stillCounting to event.daysElapsed)
        assertEquals(
            listOf(
                MomentumDay(LocalDate.parse("2026-11-11"), 5_000, 400_000, false),
                MomentumDay(LocalDate.parse("2026-11-13"), 0, 0, true),
            ),
            event.after,
        )
        assertEquals(
            listOf(MomentumOtherBuy(12, LocalDate.parse("2026-11-11"), 400_000, null, "Uncategorized", "#8E8E93")),
            event.others,
        )
        assertEquals(listOf(MomentumBin(null, 0.5, 1), MomentumBin(2.0, null, 3)), report.bins)
        assertEquals(listOf(MomentumCategoryAverage(2, "Gadgets", "#5856D6", 4, 1.25)), report.byCategory)
    }

    @Test
    fun `an open period sends empty bounds`() = runTest {
        val store = MomentumStore(sample)
        val repository = MomentumRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.report(DateRange(), MomentumOptions()).first()
        assertEquals(listOf("" to ""), store.calls.map { it.from to it.to })
        assertEquals(MomentumOptionsInput(null, emptyList()), store.calls.single().options)
    }

    @Test
    fun `a refused amount reaches the screen as its error code`() = runTest {
        val repository = MomentumRepositoryImpl(fakeRunner(MomentumStore(null), StandardTestDispatcher(testScheduler)))
        val error =
            assertFailsWith<DomainError> { repository.report(DateRange(), MomentumOptions(thresholdMinor = 0)).first() }
        assertEquals(ErrorCode.AmountNotPositive, error.code)
    }
}
