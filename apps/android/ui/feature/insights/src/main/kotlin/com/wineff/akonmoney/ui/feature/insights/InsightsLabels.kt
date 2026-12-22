package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.LocalDate

@Composable
internal fun shortDate(date: LocalDate): String = date.format(DateFormats.formatter(DateSkeleton.Day, currentLocale()))
