package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AlertDialogContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerActions
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

private val ListRowPadding = 12.dp

@Stable
class EditorDialogActions(
    val onDismiss: () -> Unit = {},
    val onCurrency: (Currency) -> Unit = {},
    val onDate: (LocalDate) -> Unit = {},
    val onTime: (LocalTime) -> Unit = {},
    val onConfirmRate: (String) -> Unit = {},
    val onRateText: (String) -> Unit = {},
)

internal fun tagPickerActions(viewModel: DraftViewModel) = TagPickerActions(
    onToggle = viewModel::pickerToggle,
    onRemove = viewModel::pickerRemove,
    onQuery = viewModel::pickerQuery,
    onCategory = viewModel::pickerCategory,
    onDone = viewModel::confirmTags,
    onDismiss = viewModel::dismissDialog,
)

@Composable
internal fun EditorDialogHost(
    dialog: EditorDialog?,
    draft: Draft,
    currencies: List<Currency>,
    tagGroups: List<TagGroup>,
    picker: TagPickerState?,
    viewModel: DraftViewModel,
) {
    val actions =
        remember(viewModel) {
            EditorDialogActions(
                onDismiss = viewModel::dismissDialog,
                onCurrency = viewModel::setCurrency,
                onDate = viewModel::setDate,
                onTime = viewModel::setTime,
                onConfirmRate = viewModel::confirmManualRate,
                onRateText = viewModel::previewManualRate,
            )
        }
    val pickerActions = remember(viewModel) { tagPickerActions(viewModel) }
    val ratePreview by viewModel.ratePreview.collectAsStateWithLifecycle()
    EditorDialogHost(dialog, draft, currencies, tagGroups, picker, ratePreview, actions, pickerActions)
}

@Composable
internal fun EditorDialogHost(
    dialog: EditorDialog?,
    draft: Draft,
    currencies: List<Currency>,
    tagGroups: List<TagGroup>,
    picker: TagPickerState?,
    ratePreview: String?,
    actions: EditorDialogActions,
    pickerActions: TagPickerActions,
) {
    when (dialog) {
        EditorDialog.CurrencyPicker -> CurrencyPickerDialog(currencies, draft.currency, actions)

        EditorDialog.TagPicker ->
            TagPickerSheet(
                stringResource(R.string.editor_tags),
                tagGroups,
                picker ?: TagPickerState(draft.tagIds),
                pickerActions,
            )

        EditorDialog.DatePicker -> DatePickerDialog(draft.date, actions)

        EditorDialog.TimePicker -> TimePickerDialog(draft.time, actions)

        is EditorDialog.ManualRate ->
            BasicAlertDialog(onDismissRequest = actions.onDismiss) {
                ManualRateCard(dialog, ratePreview, actions)
            }

        EditorDialog.Discard, null -> Unit
    }
}

@Composable
private fun CurrencyPickerDialog(currencies: List<Currency>, selected: Currency, actions: EditorDialogActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(text = stringResource(R.string.editor_currency)) },
        text = {
            LazyColumn {
                items(currencies, key = { it.code }) { currency ->
                    Row(
                        modifier =
                        Modifier
                            .fillMaxWidth()
                            .clickable { actions.onCurrency(currency) }
                            .padding(vertical = ListRowPadding),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.editor_currency_row, currency.code, currency.symbol),
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyLarge,
                        )
                        if (currency.code == selected.code) {
                            Icon(AkonIcons.Check, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
private fun DatePickerDialog(date: LocalDate, actions: EditorDialogActions) {
    val state =
        rememberDatePickerState(
            initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
    DatePickerDialog(
        onDismissRequest = actions.onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val millis = state.selectedDateMillis
                    if (millis == null) {
                        actions.onDismiss()
                    } else {
                        actions.onDate(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
            ) { Text(text = stringResource(R.string.editor_ok)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DatePicker(state = state)
    }
}

@Composable
private fun TimePickerDialog(time: LocalTime, actions: EditorDialogActions) {
    val state = rememberTimePickerState(initialHour = time.hour, initialMinute = time.minute, is24Hour = true)
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        text = { TimePicker(state = state) },
        confirmButton = {
            TextButton(onClick = { actions.onTime(LocalTime.of(state.hour, state.minute)) }) {
                Text(text = stringResource(R.string.editor_ok))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
fun ManualRateCard(
    dialog: EditorDialog.ManualRate,
    preview: String?,
    actions: EditorDialogActions,
    modifier: Modifier = Modifier,
) {
    var text by rememberSaveable(dialog) { mutableStateOf(dialog.initial) }
    LaunchedEffect(dialog, text) { actions.onRateText(text) }
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        AlertDialogContent(
            title = { Text(text = stringResource(R.string.rate_title, dialog.currency.code)) },
            buttons = {
                Row(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                    TextButton(onClick = actions.onDismiss) {
                        Text(text = stringResource(CoreR.string.action_cancel))
                    }
                    TextButton(
                        onClick = { actions.onConfirmRate(text) },
                        enabled = validRate(text) != null,
                    ) { Text(text = stringResource(R.string.rate_use)) }
                }
            },
            text = { ManualRateBody(dialog, text, preview) { text = it } },
        )
    }
}

@Composable
private fun ManualRateBody(dialog: EditorDialog.ManualRate, text: String, preview: String?, onText: (String) -> Unit) {
    val mainUnit =
        if (dialog.main.code == DomainConstants.DEFAULT_MAIN_CURRENCY) {
            stringResource(R.string.rate_main_unit_default)
        } else {
            dialog.main.code
        }
    val instruction =
        stringResource(R.string.rate_instruction, mainUnit, dialog.currency.code, shortDateText(dialog.date))
    val reason =
        when (dialog.reason) {
            RatePromptReason.NoOnlineRate -> stringResource(R.string.rate_reason_no_online)
            RatePromptReason.Unavailable -> stringResource(R.string.rate_reason_unavailable)
            RatePromptReason.Override -> null
        }
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium)) {
        Text(text = listOfNotNull(reason, instruction).joinToString(" "))
        OutlinedTextField(
            value = text,
            onValueChange = { value -> onText(value.filter { it.isDigit() || it == EditorConstants.DECIMAL_POINT }) },
            modifier = Modifier.fillMaxWidth().testTag(TestTags.RATE_INPUT),
            singleLine = true,
            label = { Text(text = stringResource(R.string.rate_field, dialog.currency.code)) },
            suffix = { Text(text = dialog.main.symbol) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            textStyle = MaterialTheme.typography.bodyLarge,
        )
        rateFootnote(dialog, preview.takeIf { validRate(text) != null })?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun rateFootnote(dialog: EditorDialog.ManualRate, converted: String?): String? {
    val lastKnown =
        dialog.lastKnown?.let { stringResource(R.string.rate_last_used, it.rate, shortDateText(it.date)) }
    val amount = dialog.amountMinor
    val preview =
        if (amount != null && converted != null) {
            stringResource(
                R.string.rate_preview,
                minorToInput(amount, dialog.currency.exponent),
                dialog.currency.code,
                converted,
            )
        } else {
            null
        }
    return listOfNotNull(lastKnown, preview).takeIf { it.isNotEmpty() }
        ?.joinToString(stringResource(R.string.rate_separator))
}

private fun validRate(text: String): BigDecimal? = text.trim().toBigDecimalOrNull()?.takeIf { it.signum() > 0 }
