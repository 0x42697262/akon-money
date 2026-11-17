package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.settings.Preference
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
internal fun rowsGroup(
    state: SettingsState,
    actions: SettingsActions,
    onEditCustom: () -> Unit,
): Preference.PreferenceGroup {
    val prefs = state.preferences
    val custom = prefs.emptyNoteMode == EmptyNoteMode.Custom
    return Preference.PreferenceGroup(
        title = stringResource(R.string.settings_rows),
        preferenceItems =
        listOf(
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_row_style),
                value = prefs.rowStyle,
                entries =
                mapOf(
                    RowStyle.TagsFirst to stringResource(R.string.settings_row_style_tags),
                    RowStyle.NotesFirst to stringResource(R.string.settings_row_style_notes),
                ),
                onValueChange = actions.onRowStyle,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_tag_icons),
                value = prefs.tagIconsMode,
                entries =
                mapOf(
                    TagIconsMode.Circle to stringResource(R.string.settings_tag_icons_circle),
                    TagIconsMode.Pills to stringResource(R.string.settings_tag_icons_pills),
                    TagIconsMode.Both to stringResource(R.string.settings_tag_icons_both),
                    TagIconsMode.Off to stringResource(R.string.settings_tag_icons_off),
                ),
                onValueChange = actions.onTagIcons,
            ),
            Preference.PreferenceItem.ListPreference(
                title = stringResource(R.string.settings_empty_note),
                value = prefs.emptyNoteMode,
                entries =
                mapOf(
                    EmptyNoteMode.Default to stringResource(R.string.settings_empty_note_default),
                    EmptyNoteMode.Empty to stringResource(R.string.settings_empty_note_empty),
                    EmptyNoteMode.Custom to stringResource(R.string.settings_empty_note_custom),
                ),
                onValueChange = { mode ->
                    actions.onEmptyNoteMode(mode)
                    if (mode == EmptyNoteMode.Custom) onEditCustom()
                },
            ),
            Preference.PreferenceItem.TextPreference(
                title = stringResource(R.string.settings_empty_note_custom_title),
                subtitle = prefs.emptyNoteText.ifBlank { stringResource(R.string.settings_empty_note_custom_unset) },
                visible = custom,
                onClick = onEditCustom,
            ),
        ),
    )
}

@Composable
internal fun EmptyNoteTextDialog(initial: String, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var text by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = stringResource(R.string.settings_empty_note_custom_title)) },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.take(DomainConstants.MAX_NOTE_LENGTH) },
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.SETTINGS_EMPTY_NOTE_INPUT),
                    singleLine = true,
                    supportingText = {
                        Text(
                            text =
                            stringResource(R.string.settings_empty_note_custom_hint, DomainConstants.MAX_NOTE_LENGTH),
                        )
                    },
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onSave(text) },
                modifier = Modifier.testTag(TestTags.SETTINGS_EMPTY_NOTE_SAVE),
            ) { Text(text = stringResource(R.string.settings_empty_note_save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
