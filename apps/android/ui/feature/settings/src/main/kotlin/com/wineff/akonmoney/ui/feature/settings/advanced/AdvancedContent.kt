package com.wineff.akonmoney.ui.feature.settings.advanced

import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.format.formatBytes
import com.wineff.akonmoney.ui.core.icons.SettingsIcons
import com.wineff.akonmoney.ui.core.settings.Preference
import com.wineff.akonmoney.ui.core.settings.widget.SwitchPreferenceWidget
import com.wineff.akonmoney.ui.core.settings.widget.TextPreferenceWidget
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.settings.R
import com.wineff.akonmoney.ui.feature.settings.SettingsPage
import com.wineff.akonmoney.ui.feature.settings.SettingsScaffold
import java.text.NumberFormat
import com.wineff.akonmoney.ui.core.R as CoreR

private val LogTextSize = 11.sp
private val LogLineHeight = 15.sp

@Stable
class AdvancedActions(
    val onBack: () -> Unit = {},
    val onLogging: (Boolean) -> Unit = {},
    val onOpenLog: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Stable
class DebugLogActions(
    val onBack: () -> Unit = {},
    val onLogging: (Boolean) -> Unit = {},
    val onExport: () -> Unit = {},
    val onAskClear: () -> Unit = {},
    val onDismissClear: () -> Unit = {},
    val onConfirmClear: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
private fun logSummary(info: DebugLogInfo): String =
    pluralStringResource(R.plurals.settings_debug_info, info.entries, info.entries, formatBytes(info.sizeBytes))

@Composable
fun AdvancedContent(state: AdvancedState, actions: AdvancedActions, snackbarHostState: SnackbarHostState? = null) {
    val log = state.log
    val stats = state.stats
    val items =
        listOf(
            Preference.PreferenceGroup(
                title = stringResource(R.string.settings_debug_group),
                preferenceItems =
                listOf(
                    Preference.PreferenceItem.SwitchPreference(
                        title = stringResource(R.string.settings_debug_switch),
                        subtitle = stringResource(R.string.settings_debug_switch_summary),
                        checked = log?.enabled == true,
                        onCheckedChange = actions.onLogging,
                    ),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.settings_debug_view),
                        subtitle = log?.let { logSummary(it) },
                        icon = SettingsIcons.Article,
                        showChevron = true,
                        onClick = actions.onOpenLog,
                    ),
                ),
            ),
            Preference.PreferenceGroup(
                title = stringResource(R.string.settings_database_group),
                preferenceItems =
                listOf(
                    databaseItem(state, actions.onRetry),
                    Preference.PreferenceItem.TextPreference(
                        title = stringResource(R.string.settings_schema_version),
                        subtitle = stats?.schemaVersion?.toString(),
                    ),
                ),
            ),
        )
    SettingsPage(stringResource(R.string.settings_advanced), actions.onBack, items, snackbarHostState)
}

@Composable
private fun databaseItem(state: AdvancedState, onRetry: () -> Unit): Preference.PreferenceItem.TextPreference {
    val number = NumberFormat.getIntegerInstance(currentLocale())
    if (state.load == LoadState.Error) {
        return Preference.PreferenceItem.TextPreference(
            title = stringResource(R.string.settings_database),
            subtitle = stringResource(CoreR.string.error_load_row),
            icon = SettingsIcons.Database,
            onClick = onRetry,
        )
    }
    return Preference.PreferenceItem.TextPreference(
        title = stringResource(R.string.settings_database),
        subtitle =
        state.stats?.let {
            stringResource(
                R.string.settings_database_summary,
                number.format(it.expenseCount),
                number.format(it.tagCount),
                formatBytes(it.sizeBytes),
            )
        },
        icon = SettingsIcons.Database,
    )
}

@Composable
fun DebugLogContent(
    state: DebugLogState,
    actions: DebugLogActions,
    snackbarHostState: SnackbarHostState? = null,
    listState: LazyListState = rememberLazyListState(),
) {
    SettingsScaffold(
        title = stringResource(R.string.debug_log_title),
        onBack = actions.onBack,
        snackbarHostState = snackbarHostState,
        actions = { DebugLogToolbar(state, actions) },
    ) { padding ->
        if (state.load == LoadState.Error) {
            ErrorScreen(actions.onRetry, Modifier.padding(padding))
            return@SettingsScaffold
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize().testTag(TestTags.DEBUG_LOG_LIST),
            state = listState,
            contentPadding = padding,
        ) {
            item(key = KEY_SWITCH) {
                SwitchPreferenceWidget(
                    modifier = Modifier.testTag(TestTags.DEBUG_LOG_SWITCH),
                    title = stringResource(R.string.settings_debug_switch),
                    subtitle = logSummary(state.info),
                    checked = state.info.enabled,
                    onCheckedChanged = actions.onLogging,
                )
            }
            item(key = KEY_DIVIDER) { HorizontalDivider() }
            if (state.lines.isEmpty() && state.load == LoadState.Content) {
                item(key = KEY_EMPTY) {
                    TextPreferenceWidget(
                        subtitle =
                        stringResource(
                            if (state.info.enabled) R.string.debug_log_empty_on else R.string.debug_log_empty,
                        ),
                    )
                }
            }
            itemsIndexed(state.lines) { _, line ->
                Text(
                    text = line,
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .padding(
                            horizontal = MaterialTheme.padding.medium,
                            vertical = MaterialTheme.padding.extraSmall,
                        ),
                    fontFamily = FontFamily.Monospace,
                    fontSize = LogTextSize,
                    lineHeight = LogLineHeight,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (state.confirmClear) ClearDialog(state, actions)
}

@Composable
private fun RowScope.DebugLogToolbar(state: DebugLogState, actions: DebugLogActions) {
    IconButton(onClick = actions.onExport, modifier = Modifier.testTag(TestTags.DEBUG_LOG_EXPORT)) {
        Icon(SettingsIcons.FileSave, contentDescription = stringResource(R.string.debug_log_export))
    }
    IconButton(
        onClick = actions.onAskClear,
        enabled = state.info.entries > 0,
        modifier = Modifier.testTag(TestTags.DEBUG_LOG_CLEAR),
    ) {
        Icon(SettingsIcons.DeleteSweep, contentDescription = stringResource(R.string.debug_log_clear))
    }
}

@Composable
private fun ClearDialog(state: DebugLogState, actions: DebugLogActions) {
    AlertDialog(
        onDismissRequest = actions.onDismissClear,
        title = { Text(text = stringResource(R.string.debug_log_clear_title)) },
        text = {
            Text(
                text =
                pluralStringResource(R.plurals.debug_log_clear_message, state.info.entries, state.info.entries),
            )
        },
        dismissButton = {
            TextButton(onClick = actions.onDismissClear) { Text(text = stringResource(R.string.debug_log_cancel)) }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onConfirmClear,
                modifier = Modifier.testTag(TestTags.DEBUG_LOG_CLEAR_CONFIRM),
            ) {
                Text(text = stringResource(R.string.debug_log_clear))
            }
        },
    )
}

private const val KEY_SWITCH = "switch"
private const val KEY_DIVIDER = "divider"
private const val KEY_EMPTY = "empty"
