package com.wineff.akonmoney.ui.core.format

import java.time.LocalDate
import java.util.Locale

sealed interface DayLabel {
    data object Today : DayLabel

    data object Yesterday : DayLabel

    data class Date(val text: String) : DayLabel
}

fun dayLabel(day: LocalDate, today: LocalDate, locale: Locale = Locale.getDefault()): DayLabel = when (day) {
    today -> DayLabel.Today

    today.minusDays(1) -> DayLabel.Yesterday

    else -> {
        val skeleton = if (day.year == today.year) DateSkeleton.WeekdayDay else DateSkeleton.WeekdayDayYear
        DayLabel.Date(DateFormats.format(day, skeleton, locale))
    }
}
