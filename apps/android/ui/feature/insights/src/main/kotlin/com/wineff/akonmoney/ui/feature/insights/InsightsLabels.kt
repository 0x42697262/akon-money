package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle

@Composable
internal fun monthInitial(bar: ChartBar): String =
    monthOrNull(bar.key)?.format(DateTimeFormatter.ofPattern(InsightsConstants.MONTH_INITIAL_PATTERN, currentLocale()))
        .orEmpty()

@Composable
internal fun monthShort(bar: ChartBar): String =
    monthOrNull(bar.key)?.format(DateTimeFormatter.ofPattern(InsightsConstants.MONTH_SHORT_PATTERN, currentLocale()))
        .orEmpty()

@Composable
internal fun weekdayShort(bar: ChartBar): String = bar.key.toIntOrNull()?.let { DayOfWeek.of(it) }
    ?.getDisplayName(TextStyle.SHORT, currentLocale())
    .orEmpty()

@Composable
internal fun shortDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(InsightsConstants.DATE_PATTERN, currentLocale()))
