package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DateRangePicker
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDateRangePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.CsvColumnChoice
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickMode
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerContent
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.backup.R
import sh.calvin.reorderable.ReorderableCollectionItemScope
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import com.wineff.akonmoney.ui.core.R as CoreR

private val SheetSpacing = 8.dp
private val ColumnRowHeight = 56.dp
private val ColumnsMaxHeight = 480.dp

@Composable
internal fun CsvExportSheets(state: CsvExportState, actions: CsvExportActions) {
    when (val sheet = state.sheet) {
        CsvExportSheet.Columns -> Sheet(actions) { ColumnsSheetContent(state, actions) }
        CsvExportSheet.Format -> Sheet(actions) { FormatSheetContent(state, actions) }
        is CsvExportSheet.Rename -> Sheet(actions) { RenameSheetContent(sheet.key, state, actions) }
        CsvExportSheet.SavePreset -> Sheet(actions) { SavePresetContent(actions) }
        is CsvExportSheet.Tags -> Sheet(actions) { TagsSheetContent(sheet, state, actions) }
        CsvExportSheet.DateRange -> DateRangeDialog(state, actions)
        null -> Unit
    }
}

@Composable
private fun Sheet(actions: CsvExportActions, content: @Composable () -> Unit) {
    AdaptiveSheet(onDismissRequest = actions.onCloseSheet) { content() }
}

@Composable
private fun SheetTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleLarge)
}

@Composable
private fun DoneButton(onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth().testTag(TestTags.CSV_SHEET_DONE)) {
        Text(text = stringResource(R.string.csv_done))
    }
}

@Composable
internal fun ColumnsSheetContent(state: CsvExportState, actions: CsvExportActions) {
    var columns by remember(state.layout.columns) { mutableStateOf(state.layout.columns) }
    val listState = rememberLazyListState()
    val reorderState =
        rememberReorderableLazyListState(listState) { from, to ->
            val fromKey = from.key as? CsvColumnKey ?: return@rememberReorderableLazyListState
            val toKey = to.key as? CsvColumnKey ?: return@rememberReorderableLazyListState
            columns = columns.toMutableList().apply { add(to.index, removeAt(from.index)) }
            actions.onMoveColumn(fromKey, toKey)
        }
    Column(
        modifier = Modifier.padding(MaterialTheme.padding.medium).testTag(TestTags.CSV_COLUMNS_SHEET),
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) {
        SheetTitle(stringResource(R.string.csv_columns))
        LazyColumn(state = listState, modifier = Modifier.heightIn(max = ColumnsMaxHeight)) {
            itemsIndexed(columns, key = { _, column -> column.key }) { index, column ->
                ReorderableItem(reorderState, key = column.key) { dragging ->
                    val colors = MaterialTheme.colorScheme
                    Surface(
                        color = if (dragging) colors.surfaceContainerHigh else colors.surface,
                        shadowElevation = if (dragging) MaterialTheme.padding.extraSmall else 0.dp,
                    ) {
                        val neighbors = Neighbors(columns.getOrNull(index - 1)?.key, columns.getOrNull(index + 1)?.key)
                        ColumnRow(column, neighbors, state.defaultHeaders, actions)
                    }
                }
            }
        }
        Text(
            text = stringResource(R.string.csv_columns_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DoneButton(actions.onCloseSheet)
    }
}

@Composable
private fun ReorderableCollectionItemScope.ColumnRow(
    column: CsvColumnChoice,
    neighbors: Neighbors,
    defaults: Map<CsvColumnKey, String>,
    actions: CsvExportActions,
) {
    val name = stringResource(column.key.label())
    val moves = moveActions(column.key, neighbors, actions)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = ColumnRowHeight)
            .semantics {
                customActions = moves.map {
                    CustomAccessibilityAction(it.label) {
                        it.run()
                        true
                    }
                }
            }
            .testTag(TestTags.CSV_COLUMN_PREFIX + column.key.name),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = column.enabled,
            onCheckedChange = { actions.onToggleColumn(column.key) },
            modifier = Modifier.testTag(TestTags.CSV_ENABLE_PREFIX + column.key.name),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = name,
                style = MaterialTheme.typography.bodyLarge,
                color =
                if (column.enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val header = column.header.trim().ifEmpty { defaults[column.key].orEmpty() }
            Text(
                text = stringResource(R.string.csv_column_header, header),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = { actions.onOpenSheet(CsvExportSheet.Rename(column.key)) },
            modifier = Modifier.testTag(TestTags.CSV_RENAME_PREFIX + column.key.name),
        ) { Icon(AkonIcons.Edit, contentDescription = stringResource(R.string.csv_column_rename, name)) }
        MoveMenu(column.key, name, moves)
        Icon(
            AkonIcons.DragHandle,
            contentDescription = stringResource(R.string.csv_column_move, name),
            modifier =
            Modifier
                .padding(horizontal = MaterialTheme.padding.small)
                .testTag(TestTags.CSV_DRAG_PREFIX + column.key.name)
                .draggableHandle(),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

data class Neighbors(val above: CsvColumnKey?, val below: CsvColumnKey?)

private class MoveAction(val label: String, val tag: String, val run: () -> Unit)

@Composable
private fun moveActions(key: CsvColumnKey, neighbors: Neighbors, actions: CsvExportActions): List<MoveAction> {
    val up = stringResource(R.string.csv_move_up)
    val down = stringResource(R.string.csv_move_down)
    return listOfNotNull(
        neighbors.above?.let { target -> MoveAction(up, TestTags.CSV_MOVE_UP) { actions.onMoveColumn(key, target) } },
        neighbors.below?.let { target ->
            MoveAction(down, TestTags.CSV_MOVE_DOWN) { actions.onMoveColumn(key, target) }
        },
    )
}

@Composable
private fun MoveMenu(key: CsvColumnKey, name: String, moves: List<MoveAction>) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }, modifier = Modifier.testTag(TestTags.CSV_COLUMN_MENU_PREFIX + key.name)) {
            Icon(AkonIcons.MoreVert, contentDescription = stringResource(R.string.csv_column_more, name))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            moves.forEach { move ->
                DropdownMenuItem(
                    text = { Text(text = move.label) },
                    onClick = {
                        open = false
                        move.run()
                    },
                    modifier = Modifier.testTag(move.tag),
                )
            }
        }
    }
}

@Composable
internal fun FormatSheetContent(state: CsvExportState, actions: CsvExportActions) {
    val format = state.layout.format
    Column(
        modifier =
        Modifier
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.padding.medium)
            .testTag(TestTags.CSV_FORMAT_SHEET),
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) {
        SheetTitle(stringResource(R.string.csv_format))
        SwitchRow(
            title = stringResource(R.string.csv_format_divided),
            subtitle = stringResource(R.string.csv_format_divided_off),
            checked = format.amountsDivided,
            tag = TestTags.CSV_DIVIDED,
            onChange = actions.onAmountsDivided,
        )
        SwitchRow(
            title = stringResource(R.string.csv_format_date_only),
            subtitle = stringResource(R.string.csv_format_date_only_off),
            checked = format.dateOnly,
            tag = TestTags.CSV_DATE_ONLY,
            onChange = actions.onDateOnly,
        )
        SwitchRow(
            title = stringResource(R.string.csv_format_tag_ids),
            subtitle = stringResource(R.string.csv_format_tag_ids_hint),
            checked = format.tagsAsIds,
            tag = TestTags.CSV_TAG_IDS,
            onChange = actions.onTagsAsIds,
        )
        Text(text = stringResource(R.string.csv_format_separator), style = MaterialTheme.typography.bodyLarge)
        Text(
            text = stringResource(R.string.csv_format_separator_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            CsvSeparator.entries.forEachIndexed { index, separator ->
                SegmentedButton(
                    selected = format.separator == separator,
                    onClick = { actions.onSeparator(separator) },
                    shape = SegmentedButtonDefaults.itemShape(index, CsvSeparator.entries.size),
                    modifier = Modifier.testTag(TestTags.CSV_SEPARATOR_PREFIX + separator.name),
                    label = { Text(text = stringResource(separator.label())) },
                )
            }
        }
        DoneButton(actions.onCloseSheet)
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, tag: String, onChange: (Boolean) -> Unit) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(modifier = Modifier.weight(1f).padding(end = MaterialTheme.padding.medium)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(checked = checked, onCheckedChange = onChange, modifier = Modifier.testTag(tag))
    }
}

@Composable
internal fun RenameSheetContent(key: CsvColumnKey, state: CsvExportState, actions: CsvExportActions) {
    val column = state.layout.columns.firstOrNull { it.key == key } ?: return
    var text by rememberSaveable(key) { mutableStateOf(column.header) }
    TextSheet(
        title = stringResource(R.string.csv_rename_title),
        label = stringResource(key.label()),
        hint = stringResource(R.string.csv_rename_hint, state.defaultHeaders[key].orEmpty()),
        text = text,
        onText = { text = it },
        onCancel = { actions.onOpenSheet(CsvExportSheet.Columns) },
        onSave = { actions.onRenameColumn(key, text) },
    )
}

@Composable
internal fun SavePresetContent(actions: CsvExportActions) {
    var text by rememberSaveable { mutableStateOf("") }
    TextSheet(
        title = stringResource(R.string.csv_save_preset),
        label = stringResource(R.string.csv_preset_name),
        hint = stringResource(R.string.csv_save_preset_hint),
        text = text,
        onText = { text = it.take(CsvExportConstants.MAX_PRESET_NAME) },
        onCancel = actions.onCloseSheet,
        onSave = { actions.onSavePreset(text) },
        canSave = text.isNotBlank(),
    )
}

@Composable
private fun TextSheet(
    title: String,
    label: String,
    hint: String,
    text: String,
    onText: (String) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
    canSave: Boolean = true,
) {
    Column(
        modifier = Modifier.padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(SheetSpacing),
    ) {
        SheetTitle(title)
        OutlinedTextField(
            value = text,
            onValueChange = onText,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.CSV_TEXT_FIELD),
            singleLine = true,
            label = { Text(text = label) },
        )
        Text(
            text = hint,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onCancel) { Text(text = stringResource(CoreR.string.action_cancel)) }
            Button(onClick = onSave, enabled = canSave, modifier = Modifier.testTag(TestTags.CSV_TEXT_SAVE)) {
                Text(text = stringResource(R.string.csv_save))
            }
        }
    }
}

@Composable
internal fun TagsSheetContent(sheet: CsvExportSheet.Tags, state: CsvExportState, actions: CsvExportActions) {
    TagPickerContent(
        title = stringResource(CoreR.string.tag_picker_filter_title),
        groups = state.groups,
        state =
        TagPickerState(
            selected = state.includeTags.map { it.id },
            query = sheet.query,
            category = sheet.category,
            excluded = state.excludeTags.map { it.id },
        ),
        actions = actions.tagPicker,
        mode = TagPickMode.Filter,
    )
}

@Composable
private fun DateRangeDialog(state: CsvExportState, actions: CsvExportActions) {
    val (start, end) = if (state.range == CsvRange.Custom) state.from to state.to else null to null
    val picker =
        rememberDateRangePickerState(
            initialSelectedStartDateMillis = start?.toEpochMillis(),
            initialSelectedEndDateMillis = end?.toEpochMillis(),
        )
    DatePickerDialog(
        onDismissRequest = actions.onCloseSheet,
        confirmButton = {
            TextButton(
                onClick = {
                    val first = picker.selectedStartDateMillis
                    if (first != null) {
                        actions.onCustomRange(
                            first.toLocalDate(),
                            (picker.selectedEndDateMillis ?: first).toLocalDate(),
                        )
                    }
                },
            ) { Text(text = stringResource(R.string.csv_range_ok)) }
        },
        dismissButton = {
            TextButton(onClick = actions.onCloseSheet) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    ) {
        DateRangePicker(state = picker, title = { Text(text = stringResource(R.string.csv_range_pick)) })
    }
}

private fun LocalDate.toEpochMillis(): Long = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private fun Long.toLocalDate(): LocalDate = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()
