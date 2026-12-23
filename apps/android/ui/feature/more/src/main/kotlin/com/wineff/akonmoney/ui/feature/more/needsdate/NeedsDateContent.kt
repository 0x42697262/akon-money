package com.wineff.akonmoney.ui.feature.more.needsdate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AppBar
import com.wineff.akonmoney.ui.core.components.EmptyScreen
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.more.R
import java.time.Instant
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

@Composable
fun NeedsDateContent(state: NeedsDateState, actions: NeedsDateActions, snackbarHostState: SnackbarHostState? = null) {
    Scaffold(
        topBar = { scrollBehavior ->
            AppBar(
                title = stringResource(R.string.needs_date_title),
                navigateUp = actions.onBack,
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHostState = snackbarHostState,
    ) { padding ->
        when (state.load) {
            LoadState.Loading -> LoadingScreen(modifier = Modifier.padding(padding))

            LoadState.Error -> ErrorScreen(onRetry = actions.onRetry, modifier = Modifier.padding(padding))

            LoadState.Empty ->
                EmptyScreen(
                    title = stringResource(R.string.needs_date_empty_title),
                    modifier = Modifier.padding(padding).testTag(TestTags.NEEDS_DATE_EMPTY),
                    message = stringResource(R.string.needs_date_empty_message),
                    icon = AkonIcons.Event,
                )

            LoadState.Content ->
                LazyColumn(
                    modifier = Modifier.fillMaxSize().testTag(TestTags.NEEDS_DATE_LIST),
                    contentPadding = padding,
                ) {
                    item { Intro() }
                    items(state.rows, key = { it.id }) { row ->
                        UndatedRowItem(row = row, enabled = !state.saving, onPick = actions.onPick)
                        HorizontalDivider()
                    }
                }
        }
    }
    when (state.dialog) {
        is NeedsDateDialog.PickDate -> PickDateDialog(actions)
        null -> Unit
    }
}

@Composable
private fun Intro() {
    Column(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = stringResource(R.string.needs_date_intro),
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
    }
}

@Composable
private fun UndatedRowItem(row: UndatedRow, enabled: Boolean, onPick: (Long) -> Unit) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(TestTags.NEEDS_DATE_ROW_PREFIX + row.id)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = row.amount, style = MaterialTheme.typography.titleMedium)
            Text(text = tagsText(row.tags), style = MaterialTheme.typography.bodyMedium)
            if (row.note.isNotEmpty()) {
                Text(
                    text = row.note,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = savedAsText(row.savedAs),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(
            onClick = { onPick(row.id) },
            enabled = enabled,
            modifier = Modifier.testTag(TestTags.NEEDS_DATE_SET_PREFIX + row.id),
        ) {
            Text(text = stringResource(R.string.needs_date_set))
        }
    }
}

@Composable
private fun tagsText(tags: List<String>): String = if (tags.isEmpty()) {
    stringResource(R.string.needs_date_no_tags)
} else {
    tags.joinToString(stringResource(R.string.needs_date_tag_separator))
}

@Composable
private fun savedAsText(savedAs: String): String = if (savedAs.isBlank()) {
    stringResource(R.string.needs_date_saved_as_blank)
} else {
    stringResource(R.string.needs_date_saved_as, savedAs)
}

@Composable
private fun PickDateDialog(actions: NeedsDateActions) {
    val state = rememberDatePickerState()
    DatePickerDialog(
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.testTag(TestTags.NEEDS_DATE_PICKER),
        confirmButton = {
            TextButton(
                onClick = {
                    state.selectedDateMillis?.let { millis ->
                        actions.onDate(Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate())
                    }
                },
                enabled = state.selectedDateMillis != null,
                modifier = Modifier.testTag(TestTags.NEEDS_DATE_PICKER_CONFIRM),
            ) { Text(text = stringResource(R.string.needs_date_picker_ok)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DatePicker(state = state)
    }
}
