package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.NormalMonth
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.MonthCurveOut
import com.wineff.akonmoney.ffi.NormalMonthOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

private const val MANILA_MINUTES = 480
private const val FOOD_TAG = 7L

private fun curveOut(month: String, normal: NormalMonthOut?) = MonthCurveOut(
    month = month,
    daysInMonth = 30,
    elapsedDays = 2,
    isCurrent = true,
    daily = listOf(100, 0),
    cumulative = listOf(100, 100),
    totalMinor = 100,
    normal = normal,
    lastMonth = listOf(50, 80),
    projection = listOf(100, 140),
    projectedTotalMinor = 1_400,
    changeVsNormal = 0.18,
    perDayMinor = 50,
    medianDayMinor = 50,
    biggestDayMinor = 100,
    biggestDay = 1,
)

private class CurvesStore : FakeStore() {
    val calls = mutableListOf<Triple<ExpenseQueryInput, String, Int>>()

    override fun monthCurves(query: ExpenseQueryInput, asOf: String, zoneMinutes: Int): List<MonthCurveOut> {
        calls += Triple(query, asOf, zoneMinutes)
        return listOf(
            curveOut("2026-11", NormalMonthOut(4, listOf(90, 120), listOf(60, 100), listOf(110, 150))),
            curveOut("November", null),
        )
    }
}

class MonthCurvesTest {
    @Test
    fun `month curves pass the history query and map to the domain`() = runTest {
        val store = CurvesStore()
        val expenses = ExpenseRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val query =
            ExpenseQuery(
                tagFilters = mapOf(FOOD_TAG to TagFilterState.Include),
                range = DateRange(LocalDate.of(2026, 10, 1), null),
            )

        val curves = expenses.monthCurves(query, LocalDate.of(2026, 11, 15)).first()

        assertEquals(
            listOf(
                MonthCurve(
                    month = YearMonth.of(2026, 11),
                    daysInMonth = 30,
                    elapsedDays = 2,
                    isCurrent = true,
                    daily = listOf(100, 0),
                    cumulative = listOf(100, 100),
                    totalMinor = 100,
                    normal = NormalMonth(4, listOf(90, 120), listOf(60, 100), listOf(110, 150)),
                    lastMonth = listOf(50, 80),
                    projection = listOf(100, 140),
                    projectedTotalMinor = 1_400,
                    changeVsNormal = 0.18,
                    perDayMinor = 50,
                    medianDayMinor = 50,
                    biggestDayMinor = 100,
                    biggestDay = 1,
                ),
            ),
            curves,
        )
        val (input, asOf, zone) = store.calls.single()
        assertEquals(listOf(FOOD_TAG), input.tagIds)
        assertEquals("2026-10-01", input.from)
        assertEquals("2026-11-15", asOf)
        assertEquals(MANILA_MINUTES, zone)
    }
}
