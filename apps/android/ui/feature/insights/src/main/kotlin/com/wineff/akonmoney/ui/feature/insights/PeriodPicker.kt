package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.components.DropdownMenu
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

private val ChipIconSize = 18.dp

@Composable
internal fun periodLabel(period: InsightsPeriod, from: LocalDate?, to: LocalDate?): String {
    if (period.range != InsightsRange.Custom || from == null || to == null) {
        return stringResource(period.range.title())
    }
    val skeleton = if (from.year == to.year) DateSkeleton.Day else DateSkeleton.DayYear
    val locale = currentLocale()
    return stringResource(
        R.string.insights_period_span,
        DateFormats.format(from, skeleton, locale),
        DateFormats.format(to, skeleton, locale),
    )
}

@Composable
internal fun PeriodChip(
    label: String,
    range: InsightsRange,
    onRange: (InsightsRange) -> Unit,
    chipTestTag: String,
    rangeTestTagPrefix: String,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Box(modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium)) {
        FilterChip(
            selected = true,
            onClick = { open = true },
            modifier = Modifier.testTag(chipTestTag),
            label = { Text(text = label) },
            leadingIcon = {
                Icon(AkonIcons.DateRange, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
            trailingIcon = {
                Icon(AkonIcons.ExpandMore, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            InsightsRange.entries.forEach { option ->
                DropdownMenuItem(
                    text = { Text(text = stringResource(option.title())) },
                    onClick = {
                        open = false
                        onRange(option)
                    },
                    modifier = Modifier.testTag(rangeTestTagPrefix + option.name.lowercase()),
                    trailingIcon = {
                        if (option == range) Icon(AkonIcons.Check, contentDescription = null)
                    },
                )
            }
        }
    }
}

@Composable
internal fun PeriodRangeDialog(
    from: LocalDate?,
    to: LocalDate?,
    onConfirm: (LocalDate, LocalDate) -> Unit,
    onDismiss: () -> Unit,
) {
    val picker =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = from?.toEpochMillis(),
            initialSelectedEndDateMillis = to?.toEpochMillis(),
        )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val start = picker.selectedStartDateMillis
                    if (start != null) {
                        onConfirm(start.toLocalDate(), (picker.selectedEndDateMillis ?: start).toLocalDate())
                    }
                },
            ) { Text(text = stringResource(R.string.insights_custom_range)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DateRangePicker(state = picker, title = { Text(text = stringResource(R.string.insights_custom_range)) })
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
