package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun shortDate(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(InsightsConstants.DATE_PATTERN, currentLocale()))
