package com.wineff.akonmoney.ui.feature.settings.currency

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.settings.widget.ChevronWidget
import com.wineff.akonmoney.ui.core.settings.widget.PreferenceGroupHeader
import com.wineff.akonmoney.ui.core.settings.widget.SwitchPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.settings.R
import com.wineff.akonmoney.ui.feature.settings.SettingsConstants
import com.wineff.akonmoney.ui.feature.settings.SettingsScaffold
import java.text.NumberFormat
import java.time.LocalDate
import com.wineff.akonmoney.ui.core.R as CoreR

private val DialogRowPadding = 4.dp
private val ProgressSpacing = 12.dp
private const val KEY_MAIN = "main"
private const val KEY_ONLINE = "online"
private const val KEY_ADD_SHEET = "add_sheet"
private const val KEY_RATES_HEADER = "rates_header"
private const val KEY_RATES_EMPTY = "rates_empty"
private const val ADD_SHEET_SEPARATOR = ", "

@Stable
class CurrencySettingsActions(
    val onBack: () -> Unit = {},
    val onOpenMainPicker: () -> Unit = {},
    val onPickMain: (Currency) -> Unit = {},
    val onConfirmSwitch: () -> Unit = {},
    val onCancelSwitch: () -> Unit = {},
    val onDismiss: () -> Unit = {},
    val onOnlineRates: (Boolean) -> Unit = {},
    val onOpenAddSheetPicker: () -> Unit = {},
    val onToggleAddSheet: (String) -> Unit = {},
    val onSaveAddSheet: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
private fun shortDate(date: LocalDate): String = date.format(DateFormats.formatter(DateSkeleton.Day, currentLocale()))

@Composable
private fun sourceLabel(source: RateOrigin): String = stringResource(
    when (source) {
        RateOrigin.Ecb -> R.string.currency_source_ecb
        RateOrigin.EcbProvisional -> R.string.currency_source_provisional
        RateOrigin.Manual -> R.string.currency_source_manual
        RateOrigin.Same -> R.string.currency_source_same
    },
)

@Composable
fun CurrencySettingsContent(
    state: CurrencySettingsState,
    actions: CurrencySettingsActions,
    snackbarHostState: SnackbarHostState? = null,
) {
    SettingsScaffold(stringResource(R.string.settings_currency), actions.onBack, snackbarHostState) { padding ->
        if (state.load == LoadState.Error) {
            ErrorScreen(actions.onRetry, Modifier.padding(padding))
            return@SettingsScaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.CURRENCY_LIST),
            contentPadding = padding,
        ) {
            item(key = KEY_MAIN) {
                TextPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.CURRENCY_MAIN),
                    title = stringResource(R.string.currency_main),
                    subtitle = state.main?.let { stringResource(R.string.currency_main_summary, it.code, it.symbol) },
                    widget = { ChevronWidget() },
                    onPreferenceClick = actions.onOpenMainPicker,
                )
            }
            item(key = KEY_ONLINE) {
                SwitchPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.CURRENCY_ONLINE),
                    title = stringResource(R.string.currency_online),
                    subtitle = stringResource(R.string.currency_online_summary),
                    checked = state.onlineRates,
                    onCheckedChanged = actions.onOnlineRates,
                )
            }
            item(key = KEY_ADD_SHEET) {
                TextPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.CURRENCY_ADD_SHEET),
                    title = stringResource(R.string.currency_add_sheet),
                    subtitle = state.addSheetCodes.joinToString(ADD_SHEET_SEPARATOR),
                    widget = { ChevronWidget() },
                    onPreferenceClick = actions.onOpenAddSheetPicker,
                )
            }
            item(key = KEY_RATES_HEADER) { PreferenceGroupHeader(stringResource(R.string.currency_saved_rates)) }
            if (state.savedRates.isEmpty() && state.load == LoadState.Content) {
                item(key = KEY_RATES_EMPTY) { HintText(stringResource(R.string.currency_saved_rates_empty)) }
            }
            items(state.savedRates, key = { it.fromCode + it.toCode }) { saved -> SavedRateRow(saved) }
        }
    }
    CurrencyDialogHost(state, actions)
}

@Composable
private fun SavedRateRow(saved: SavedRate) {
    TextPreferenceWidget(
        modifier = Modifier.testTag(TestTags.CURRENCY_RATE_PREFIX + saved.fromCode + saved.toCode),
        title = stringResource(R.string.currency_pair, saved.fromCode, saved.toCode),
        subtitle =
        stringResource(
            R.string.currency_rate_line,
            saved.rate.rate,
            shortDate(saved.rate.date),
            sourceLabel(saved.rate.source),
        ),
    )
}

@Composable
private fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun CurrencyDialogHost(state: CurrencySettingsState, actions: CurrencySettingsActions) {
    when (val dialog = state.dialog) {
        CurrencyDialog.MainPicker -> MainPickerDialog(state, actions)
        is CurrencyDialog.AddSheetPicker -> AddSheetDialog(state, dialog, actions)
        is CurrencyDialog.ConfirmSwitch -> ConfirmSwitchDialog(dialog.target, state.expenseCount, actions)
        is CurrencyDialog.Switching -> SwitchingDialog(dialog, state.expenseCount, actions)
        is CurrencyDialog.MissingRates -> MissingRatesDialog(dialog, actions)
        is CurrencyDialog.Failed -> FailedDialog(dialog, actions)
        null -> Unit
    }
}

@Composable
private fun currencyRow(currency: Currency): String {
    val label =
        if (currency.symbol == currency.code) {
            currency.code
        } else {
            stringResource(R.string.currency_row, currency.code, currency.symbol)
        }
    return if (currency.onlineRates) label else stringResource(R.string.currency_row_manual, label)
}

@Composable
private fun MainPickerDialog(state: CurrencySettingsState, actions: CurrencySettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(text = stringResource(R.string.currency_main)) },
        text = {
            LazyColumn {
                items(state.currencies, key = { it.code }) { currency ->
                    DialogRow(
                        modifier = Modifier.testTag(TestTags.CURRENCY_PICK_PREFIX + currency.code),
                        onClick = { actions.onPickMain(currency) },
                    ) {
                        RadioButton(selected = currency.code == state.main?.code, onClick = null)
                        Text(text = currencyRow(currency), style = MaterialTheme.typography.bodyLarge)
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
private fun AddSheetDialog(
    state: CurrencySettingsState,
    dialog: CurrencyDialog.AddSheetPicker,
    actions: CurrencySettingsActions,
) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        title = { Text(text = stringResource(R.string.currency_add_sheet)) },
        text = {
            Column {
                Text(
                    text = stringResource(R.string.currency_add_sheet_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
                LazyColumn {
                    items(state.currencies, key = { it.code }) { currency ->
                        val isMain = currency.code == state.main?.code
                        DialogRow(
                            modifier = Modifier.testTag(TestTags.CURRENCY_PICK_PREFIX + currency.code),
                            enabled = !isMain,
                            onClick = { actions.onToggleAddSheet(currency.code) },
                        ) {
                            Checkbox(
                                checked = isMain || currency.code in dialog.selected,
                                onCheckedChange = null,
                                enabled = !isMain,
                            )
                            Text(text = currencyRow(currency), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onSaveAddSheet,
                modifier = Modifier.testTag(TestTags.CURRENCY_ADD_SHEET_SAVE),
            ) {
                Text(text = stringResource(R.string.currency_save))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
private fun DialogRow(
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth().clickable(
            enabled = enabled,
            onClick = onClick,
        ).padding(vertical = DialogRowPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) { content() }
}

@Composable
private fun count(value: Long): String = NumberFormat.getIntegerInstance(currentLocale()).format(value)

@Composable
private fun ConfirmSwitchDialog(target: Currency, expenseCount: Long, actions: CurrencySettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_DIALOG),
        title = { Text(text = stringResource(R.string.currency_switch_title, target.code)) },
        text = {
            Text(
                text = pluralStringResource(R.plurals.currency_switch_text, expenseCount.toInt(), count(expenseCount)),
            )
        },
        confirmButton = {
            TextButton(
                onClick = actions.onConfirmSwitch,
                modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_CONFIRM),
            ) {
                Text(text = stringResource(R.string.currency_switch_confirm))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
private fun SwitchingDialog(dialog: CurrencyDialog.Switching, expenseCount: Long, actions: CurrencySettingsActions) {
    AlertDialog(
        onDismissRequest = {},
        modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_DIALOG),
        title = { Text(text = stringResource(R.string.currency_switch_title, dialog.target.code)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(ProgressSpacing)) {
                Text(
                    text =
                    pluralStringResource(R.plurals.currency_switching_text, expenseCount.toInt(), count(expenseCount)),
                )
                val progressModifier = Modifier.fillMaxWidth().testTag(TestTags.CURRENCY_SWITCH_PROGRESS)
                if (dialog.total == 0) {
                    LinearProgressIndicator(modifier = progressModifier)
                } else {
                    LinearProgressIndicator(
                        progress = { dialog.done.toFloat() / dialog.total },
                        modifier = progressModifier,
                    )
                }
                Text(
                    text =
                    when {
                        dialog.total == 0 -> stringResource(R.string.currency_switching_starting)

                        !dialog.cancellable -> stringResource(R.string.currency_switching_saving)

                        else ->
                            stringResource(
                                R.string.currency_switching_progress,
                                count(dialog.done.toLong()),
                                count(dialog.total.toLong()),
                            )
                    },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onCancelSwitch,
                enabled = dialog.cancellable,
                modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_CANCEL),
            ) {
                Text(text = stringResource(CoreR.string.action_cancel))
            }
        },
    )
}

@Composable
private fun MissingRatesDialog(dialog: CurrencyDialog.MissingRates, actions: CurrencySettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_DIALOG),
        title = { Text(text = stringResource(R.string.currency_missing_title, dialog.target.code)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                Text(text = stringResource(R.string.currency_missing_text))
                dialog.missing.forEach { missing ->
                    Text(
                        text =
                        pluralStringResource(
                            R.plurals.currency_missing_row,
                            missing.days,
                            missing.currencyCode,
                            missing.days,
                            shortDate(missing.firstDate),
                            reasonLabel(missing.reason),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(R.string.settings_ok)) }
        },
    )
}

@Composable
private fun reasonLabel(reason: MissingReason): String = stringResource(
    when (reason) {
        MissingReason.ManualOnly -> R.string.currency_missing_manual
        MissingReason.OnlineOff -> R.string.currency_missing_online_off
        MissingReason.Unavailable -> R.string.currency_missing_unavailable
    },
)

@Composable
private fun FailedDialog(dialog: CurrencyDialog.Failed, actions: CurrencySettingsActions) {
    AlertDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag(TestTags.CURRENCY_SWITCH_DIALOG),
        title = { Text(text = stringResource(R.string.currency_failed_title, dialog.target.code)) },
        text = {
            Text(
                text =
                stringResource(
                    R.string.currency_failed_text,
                    dialog.message ?: stringResource(CoreR.string.error_generic),
                ),
            )
        },
        confirmButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(R.string.settings_ok)) }
        },
    )
}
