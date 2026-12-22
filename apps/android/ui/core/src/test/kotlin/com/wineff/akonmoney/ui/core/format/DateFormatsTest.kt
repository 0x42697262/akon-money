package com.wineff.akonmoney.ui.core.format

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val MORNING: LocalTime = LocalTime.of(8, 5)
private val EVENING: LocalTime = LocalTime.of(20, 5)
private val DAY: LocalDate = LocalDate.of(2026, 11, 14)
private val TWELVE_HOUR = Regex("""^8:05[\s\u00A0\u202F]AM$""")
private val TWELVE_HOUR_EVENING = Regex("""^8:05[\s\u00A0\u202F]PM$""")

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class DateFormatsTest {
    @Test
    fun `24-hour clocks keep a leading zero and no day period`() {
        assertEquals("08:05", DateFormats.time(MORNING, Locale.US, is24Hour = true))
        assertEquals("20:05", DateFormats.time(EVENING, Locale.US, is24Hour = true))
    }

    @Test
    fun `12-hour clocks show the day period`() {
        val morning = DateFormats.time(MORNING, Locale.US, is24Hour = false)
        val evening = DateFormats.time(EVENING, Locale.US, is24Hour = false)
        assertTrue(TWELVE_HOUR.matches(morning), morning)
        assertTrue(TWELVE_HOUR_EVENING.matches(evening), evening)
    }

    @Test
    fun `day and month follow the locale order`() {
        assertEquals("Nov 14", DateFormats.format(DAY, DateSkeleton.Day, Locale.US))
        assertEquals("14 Nov", DateFormats.format(DAY, DateSkeleton.Day, Locale.UK))
        assertEquals("Sat, Nov 14", DateFormats.format(DAY, DateSkeleton.WeekdayDay, Locale.US))
        assertEquals("November 2026", DateFormats.format(DAY, DateSkeleton.MonthYear, Locale.US))
    }

    @Test
    fun `a date with time follows the clock setting`() {
        val stamp = LocalDateTime.of(DAY, EVENING)
        assertEquals("Nov 14, 20:05", DateFormats.dayTime(stamp, Locale.US, is24Hour = true))
        assertTrue(DateFormats.dayTime(stamp, Locale.US, is24Hour = false).endsWith("PM"))
    }
}
