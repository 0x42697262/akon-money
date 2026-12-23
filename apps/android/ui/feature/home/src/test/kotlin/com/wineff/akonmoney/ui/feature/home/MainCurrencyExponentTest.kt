package com.wineff.akonmoney.ui.feature.home

import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.report.CategoryComparison
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val YEN = Currency("JPY", "¥", 0, true)
private val DINAR = Currency("KWD", "KWD ", 3, false)
private val NOV_1 = LocalDate.parse("2026-11-01")
private val NOV_14 = LocalDate.parse("2026-11-14")

private fun pace(spent: Long, previousSameDay: Long, previousTotal: Long, projected: Long) = MonthPace(
    month = "2026-11",
    dayOfMonth = 14,
    daysInMonth = 30,
    spentMinor = spent,
    previousSameDayMinor = previousSameDay,
    previousTotalMinor = previousTotal,
    changeVsPreviousMinor = spent - previousSameDay,
    changeVsPreviousPct = 10.0,
    projectedTotalMinor = projected,
)

private fun overview(food: Long, bills: Long) = Overview(
    from = NOV_1,
    to = NOV_14,
    days = 14,
    totalMinor = food + bills,
    perDayMinor = 0,
    count = 3,
    categories =
    listOf(
        CategoryComparison("Food", "#FF9500", food, 60.0, null, null),
        CategoryComparison("Bills", "#30B0C7", bills, 40.0, null, null),
    ),
    highlights = emptyList(),
)

class MainCurrencyExponentTest {
    @Test
    fun `pace amounts follow a zero-decimal main currency`() {
        val summary = paceSummary(pace(1_235, 1_000, 3_000, 2_646), YEN)
        assertEquals(
            listOf("¥1,235", "¥235", "¥2,646", "¥3,000"),
            listOf(summary.spent, summary.change, summary.projected, summary.previousTotal),
        )
    }

    @Test
    fun `pace amounts follow a three-decimal main currency`() {
        val summary = paceSummary(pace(1_234_567, 1_000_000, 3_000_500, 2_645_501), DINAR)
        assertEquals(
            listOf("KWD 1,235", "KWD 235", "KWD 2,646", "KWD 3,001"),
            listOf(summary.spent, summary.change, summary.projected, summary.previousTotal),
        )
    }

    @Test
    fun `overview amounts follow the main currency exponent`() {
        val yen = breakdown(overview(7_210, 5_400), GroupBy.Category, null, YEN)
        assertEquals(listOf("¥12,610", "¥7,210", "¥5,400"), listOf(yen.total) + yen.rows.map { it.amount })
        val dinar = whereItWent(overview(7_210_500, 5_400_000), DINAR)
        assertEquals(listOf("KWD 7,211", "KWD 5,400"), dinar.slices.map { it.amount })
    }
}
