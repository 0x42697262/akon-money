package com.wineff.akonmoney.ui.core.format

import java.time.LocalDate
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class DayLabelTest {
    private val today = LocalDate.of(2026, 11, 14)

    @Test
    fun `same day is today`() {
        assertEquals(DayLabel.Today, dayLabel(today, today))
    }

    @Test
    fun `previous day is yesterday`() {
        assertEquals(DayLabel.Yesterday, dayLabel(today.minusDays(1), today))
    }

    @Test
    fun `older days in the same year show weekday month and day`() {
        assertEquals(DayLabel.Date("Thu, Nov 12"), dayLabel(LocalDate.of(2026, 11, 12), today, Locale.US))
    }

    @Test
    fun `future days in the same year show the date`() {
        assertEquals(DayLabel.Date("Sun, Nov 15"), dayLabel(LocalDate.of(2026, 11, 15), today, Locale.US))
    }

    @Test
    fun `other years add the year`() {
        assertEquals(DayLabel.Date("Fri, Dec 12, 2025"), dayLabel(LocalDate.of(2025, 12, 12), today, Locale.US))
    }

    @Test
    fun `yesterday across a year boundary`() {
        val newYear = LocalDate.of(2027, 1, 1)
        assertEquals(DayLabel.Yesterday, dayLabel(LocalDate.of(2026, 12, 31), newYear))
    }
}
