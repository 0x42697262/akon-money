package com.wineff.akonmoney.ui.core.format

import java.time.LocalDate
import java.time.format.DateTimeFormatter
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
        val pattern =
            if (day.year == today.year) FormatConstants.DAY_PATTERN else FormatConstants.DAY_WITH_YEAR_PATTERN
        DayLabel.Date(day.format(DateTimeFormatter.ofPattern(pattern, locale)))
    }
}
