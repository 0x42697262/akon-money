package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.model.DateRange
import java.time.LocalDate
import java.time.YearMonth

enum class InsightsRange { All, ThisMonth, LastMonth, ThreeMonths, TwelveMonths, Custom }

data class InsightsPeriod(
    val range: InsightsRange = InsightsRange.ThisMonth,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
) {
    fun resolve(today: LocalDate, firstSpentOn: LocalDate? = null): DateRange {
        val month = YearMonth.from(today)
        return when (range) {
            InsightsRange.All -> DateRange(minOf(firstSpentOn ?: today, today), today)

            InsightsRange.ThisMonth -> DateRange(month.atDay(1), month.atEndOfMonth())

            InsightsRange.LastMonth -> month.minusMonths(1).let { DateRange(it.atDay(1), it.atEndOfMonth()) }

            InsightsRange.ThreeMonths -> DateRange(month.minusMonths(THREE_MONTHS_BACK).atDay(1), today)

            InsightsRange.TwelveMonths -> DateRange(month.minusMonths(TWELVE_MONTHS_BACK).atDay(1), today)

            InsightsRange.Custom ->
                if (from != null && to != null && !to.isBefore(from)) {
                    DateRange(from, to)
                } else {
                    DateRange(month.atDay(1), month.atEndOfMonth())
                }
        }
    }

    private companion object {
        const val THREE_MONTHS_BACK = 2L
        const val TWELVE_MONTHS_BACK = 11L
    }
}
