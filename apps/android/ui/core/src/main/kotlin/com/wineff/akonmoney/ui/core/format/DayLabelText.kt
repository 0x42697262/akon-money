package com.wineff.akonmoney.ui.core.format

import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.R

@Composable
@ReadOnlyComposable
fun dayLabelText(label: DayLabel): String = when (label) {
    DayLabel.Today -> stringResource(R.string.day_today)
    DayLabel.Yesterday -> stringResource(R.string.day_yesterday)
    is DayLabel.Date -> label.text
}
