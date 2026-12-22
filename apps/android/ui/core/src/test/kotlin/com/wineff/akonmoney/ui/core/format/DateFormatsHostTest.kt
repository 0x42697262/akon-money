package com.wineff.akonmoney.ui.core.format

import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals

class DateFormatsHostTest {
    @Test
    fun `without the Android pattern generator the English fallback patterns apply`() {
        assertEquals("Sat, Nov 14", DateFormats.format(LocalDate.of(2026, 11, 14), DateSkeleton.WeekdayDay, Locale.US))
        assertEquals("08:05", DateFormats.time(LocalTime.of(8, 5), Locale.US, is24Hour = true))
        assertEquals("8:05 AM", DateFormats.time(LocalTime.of(8, 5), Locale.US, is24Hour = false))
    }
}
