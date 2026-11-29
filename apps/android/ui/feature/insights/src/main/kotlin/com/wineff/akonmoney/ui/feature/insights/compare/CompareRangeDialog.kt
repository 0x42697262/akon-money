package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
internal fun CompareRangeDialog(from: LocalDate?, to: LocalDate?, actions: CompareActions) {
    val picker =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = from?.toEpochMillis(),
            initialSelectedEndDateMillis = to?.toEpochMillis(),
        )
    DatePickerDialog(
        onDismissRequest = actions.onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val start = picker.selectedStartDateMillis
                    if (start != null) {
                        actions.onCustomRange(
                            start.toLocalDate(),
                            (picker.selectedEndDateMillis ?: start).toLocalDate(),
                        )
                    }
                },
            ) { Text(text = stringResource(R.string.insights_custom_range)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DateRangePicker(state = picker, title = { Text(text = stringResource(R.string.insights_custom_range)) })
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
