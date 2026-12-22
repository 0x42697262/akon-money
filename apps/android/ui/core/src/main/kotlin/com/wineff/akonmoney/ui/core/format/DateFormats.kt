package com.wineff.akonmoney.ui.core.format

import android.os.Build
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.platform.LocalContext
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAccessor
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

private const val HOST_JVM_SDK = 0

enum class DateSkeleton(val skeleton: String, val fallback: String) {
    Day("MMMd", "MMM d"),
    DayYear("yMMMd", "MMM d, yyyy"),
    WeekdayDay("MMMEd", "EEE, MMM d"),
    WeekdayDayYear("yMMMEd", "EEE, MMM d, yyyy"),
    DayOfMonth("d", "d"),
    Month("MMMM", "MMMM"),
    MonthYear("yMMMM", "MMMM yyyy"),
    ShortMonthYear("yMMM", "MMM yyyy"),
    DayTime24("MMMdHm", "MMM d, HH:mm"),
    DayTime12("MMMdhm", "MMM d, h:mm a"),
    Time24("Hm", "HH:mm"),
    Time12("hm", "h:mm a"),
}

object DateFormats {
    private val formatters = ConcurrentHashMap<Pair<DateSkeleton, Locale>, DateTimeFormatter>()

    fun pattern(skeleton: DateSkeleton, locale: Locale): String = if (Build.VERSION.SDK_INT == HOST_JVM_SDK) {
        skeleton.fallback
    } else {
        DateFormat.getBestDateTimePattern(locale, skeleton.skeleton)
    }

    fun formatter(skeleton: DateSkeleton, locale: Locale): DateTimeFormatter =
        formatters.getOrPut(skeleton to locale) { DateTimeFormatter.ofPattern(pattern(skeleton, locale), locale) }

    fun format(value: TemporalAccessor, skeleton: DateSkeleton, locale: Locale): String =
        formatter(skeleton, locale).format(value)

    fun time(time: LocalTime, locale: Locale, is24Hour: Boolean): String =
        format(time, if (is24Hour) DateSkeleton.Time24 else DateSkeleton.Time12, locale)

    fun dayTime(value: TemporalAccessor, locale: Locale, is24Hour: Boolean): String =
        format(value, if (is24Hour) DateSkeleton.DayTime24 else DateSkeleton.DayTime12, locale)
}

@Composable
@ReadOnlyComposable
fun is24HourClock(): Boolean = DateFormat.is24HourFormat(LocalContext.current)
