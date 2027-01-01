package com.wineff.akonmoney.ui.feature.editor.edit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ConfirmDialog
import com.wineff.akonmoney.ui.core.components.DropdownMenu
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.LoadingScreen
import com.wineff.akonmoney.ui.core.components.Scaffold
import com.wineff.akonmoney.ui.core.components.SuggestedTagChip
import com.wineff.akonmoney.ui.core.components.TagChipIcon
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.ClickableField
import com.wineff.akonmoney.ui.feature.editor.Conversion
import com.wineff.akonmoney.ui.feature.editor.Draft
import com.wineff.akonmoney.ui.feature.editor.EditorDialog
import com.wineff.akonmoney.ui.feature.editor.NoteField
import com.wineff.akonmoney.ui.feature.editor.R
import com.wineff.akonmoney.ui.feature.editor.SuggestedLabel
import com.wineff.akonmoney.ui.feature.editor.amountMedium
import com.wineff.akonmoney.ui.feature.editor.conversionColor
import com.wineff.akonmoney.ui.feature.editor.conversionText
import com.wineff.akonmoney.ui.feature.editor.dayText
import com.wineff.akonmoney.ui.feature.editor.infoText
import com.wineff.akonmoney.ui.feature.editor.timeText
import com.wineff.akonmoney.ui.core.R as CoreR

private val CurrencyFieldWidth = 120.dp
private val ChipSpacing = 8.dp
private val SmallIconSize = 18.dp
private const val STACKED_FONT_SCALE = 1.5f

@Stable
class EditActions(
    val onBack: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onExpression: (String) -> Unit = {},
    val onCurrency: () -> Unit = {},
    val onEditRate: () -> Unit = {},
    val onRemoveTag: (Long) -> Unit = {},
    val onAddSuggested: (Long) -> Unit = {},
    val onAddTag: () -> Unit = {},
    val onNote: (String) -> Unit = {},
    val onPickDate: () -> Unit = {},
    val onPickTime: () -> Unit = {},
    val onDuplicate: () -> Unit = {},
    val onDelete: () -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onKeepEditing: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun EditContent(
    state: EditState,
    actions: EditActions,
    snackbarHostState: SnackbarHostState,
    modifier: Modifier = Modifier,
    menuExpanded: Boolean = false,
) {
    Scaffold(
        modifier = modifier,
        topBar = { EditTopBar(state, actions, menuExpanded) },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        keyboardAware = true,
    ) { padding ->
        val draft = state.draft
        when {
            state.load == LoadState.Error -> ErrorScreen(actions.onRetry, Modifier.padding(padding))
            draft == null -> LoadingScreen(Modifier.padding(padding))
            else -> EditForm(state, draft, actions, Modifier.padding(padding))
        }
    }
    if (state.dialog == EditorDialog.Discard) {
        ConfirmDialog(
            title = stringResource(R.string.edit_discard_title),
            text = stringResource(
                if (state.target !=
                    null
                ) {
                    R.string.edit_draft_discard_text
                } else {
                    R.string.edit_discard_text
                },
            ),
            confirmLabel = stringResource(R.string.edit_discard_confirm),
            onConfirm = actions.onDiscard,
            onDismissRequest = actions.onKeepEditing,
            dismissLabel = stringResource(R.string.edit_discard_keep),
        )
    }
}

@Composable
private fun EditTopBar(state: EditState, actions: EditActions, menuInitiallyExpanded: Boolean) {
    var menuExpanded by remember { mutableStateOf(menuInitiallyExpanded) }
    TopAppBar(
        title = { Text(text = stringResource(titleOf(state))) },
        navigationIcon = {
            IconButton(onClick = actions.onBack) {
                Icon(AkonIcons.Close, contentDescription = stringResource(R.string.edit_close))
            }
        },
        actions = {
            if (state.hasMenu && state.draft != null) {
                Box {
                    IconButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag(TestTags.EDIT_MENU)) {
                        Icon(
                            AkonIcons.MoreVert,
                            contentDescription =
                            stringResource(CoreR.string.action_menu_overflow_description),
                        )
                    }
                    EditMenu(menuExpanded, { menuExpanded = false }, actions, draftRow = state.target != null)
                }
            }
            Button(
                onClick = actions.onSave,
                enabled = state.canSave,
                modifier = Modifier.padding(end = MaterialTheme.padding.small).testTag(TestTags.EDIT_SAVE),
            ) { Text(text = stringResource(R.string.editor_save)) }
        },
    )
}

@Composable
private fun EditMenu(expanded: Boolean, onDismiss: () -> Unit, actions: EditActions, draftRow: Boolean) {
    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (!draftRow) {
            DropdownMenuItem(
                text = { Text(text = stringResource(R.string.edit_duplicate)) },
                leadingIcon = { Icon(AkonIcons.ContentCopy, contentDescription = null) },
                onClick = {
                    onDismiss()
                    actions.onDuplicate()
                },
            )
        }
        val deleteLabel = if (draftRow) R.string.edit_draft_delete else R.string.edit_delete
        DropdownMenuItem(
            text = { Text(text = stringResource(deleteLabel), color = MaterialTheme.colorScheme.error) },
            leadingIcon = { Icon(AkonIcons.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.error) },
            onClick = {
                onDismiss()
                actions.onDelete()
            },
        )
    }
}

@Composable
private fun EditForm(state: EditState, draft: Draft, actions: EditActions, modifier: Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        AmountRow(state, draft, actions)
        TagsSection(state, actions)
        NoteField(
            note = draft.note,
            onNote = actions.onNote,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.EDIT_NOTE),
            label = stringResource(R.string.edit_note),
        )
        FieldPair(
            first = { modifier ->
                ClickableField(
                    label = stringResource(R.string.edit_date),
                    value = dayText(draft.date),
                    onClick = actions.onPickDate,
                    modifier = modifier,
                )
            },
            second = { modifier ->
                ClickableField(
                    label = stringResource(R.string.edit_time),
                    value = timeText(draft.time),
                    onClick = actions.onPickTime,
                    modifier = modifier,
                )
            },
            spacing = MaterialTheme.padding.medium,
        )
        InfoLines(state)
        DraftFooter(state)
    }
}

private fun titleOf(state: EditState): Int {
    val target = state.target
    return when {
        target != null && target.isNewRow -> R.string.edit_draft_add_title
        target != null -> R.string.edit_title
        state.isNew -> R.string.edit_new_title
        else -> R.string.edit_title
    }
}

@Composable
private fun DraftFooter(state: EditState) {
    val target = state.target ?: return
    Text(
        text =
        if (target.isNewRow) {
            stringResource(R.string.edit_draft_new_row)
        } else {
            stringResource(R.string.edit_draft_row, target.position + 1, target.count)
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.testTag(TestTags.EDIT_DRAFT_FOOTER),
    )
}

@Composable
private fun AmountRow(state: EditState, draft: Draft, actions: EditActions) {
    val main = state.main
    val invalid = state.amount is AmountPreview.Invalid
    Column {
        FieldPair(
            first = { modifier -> AmountField(draft, invalid, actions, modifier) },
            second = { modifier ->
                ClickableField(
                    label = stringResource(R.string.editor_currency),
                    value = draft.currency.code,
                    onClick = actions.onCurrency,
                    modifier = modifier,
                    trailingIcon = { Icon(AkonIcons.ExpandMore, contentDescription = null) },
                )
            },
            secondWidth = CurrencyFieldWidth,
        )
        val conversion = state.conversion
        if (conversion != null && main != null) {
            ConversionLine(conversion, draft, main, actions)
        }
    }
}

@Composable
private fun FieldPair(
    first: @Composable (Modifier) -> Unit,
    second: @Composable (Modifier) -> Unit,
    spacing: Dp = MaterialTheme.padding.small,
    secondWidth: Dp? = null,
) {
    if (LocalDensity.current.fontScale >= STACKED_FONT_SCALE) {
        Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            first(Modifier.fillMaxWidth())
            second(Modifier.fillMaxWidth())
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(spacing)) {
            first(Modifier.weight(1f))
            second(if (secondWidth != null) Modifier.width(secondWidth) else Modifier.weight(1f))
        }
    }
}

@Composable
private fun AmountField(draft: Draft, invalid: Boolean, actions: EditActions, modifier: Modifier) {
    OutlinedTextField(
        value = draft.expression,
        onValueChange = actions.onExpression,
        modifier = modifier.testTag(TestTags.EDIT_AMOUNT),
        singleLine = true,
        label = { Text(text = stringResource(R.string.edit_amount)) },
        prefix = { Text(text = draft.currency.symbol, style = MaterialTheme.typography.amountMedium) },
        textStyle = MaterialTheme.typography.amountMedium,
        isError = invalid,
        supportingText =
        if (invalid) {
            { Text(text = stringResource(R.string.editor_invalid_amount)) }
        } else {
            null
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun ConversionLine(conversion: Conversion, draft: Draft, main: Currency, actions: EditActions) {
    Row(
        modifier = Modifier.clickable(onClick = actions.onEditRate).padding(top = MaterialTheme.padding.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = conversionText(conversion, draft.currency, main),
            style = MaterialTheme.typography.bodyMedium,
            color = conversionColor(conversion),
        )
        Icon(
            AkonIcons.Edit,
            contentDescription = stringResource(R.string.editor_edit_rate),
            modifier = Modifier.padding(start = MaterialTheme.padding.extraSmall).size(SmallIconSize),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TagsSection(state: EditState, actions: EditActions) {
    Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall)) {
        Text(
            text = stringResource(R.string.editor_tags),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(ChipSpacing)) {
            state.selectedTags.forEach { tag ->
                InputChip(
                    selected = true,
                    onClick = { actions.onRemoveTag(tag.id) },
                    modifier = Modifier.testTag(TestTags.TAG_CHIP_PREFIX + tag.id),
                    label = { Text(text = tag.name) },
                    leadingIcon = { TagChipIcon(tag) },
                    trailingIcon = {
                        Icon(
                            AkonIcons.Close,
                            contentDescription = stringResource(R.string.edit_remove_tag, tag.name),
                            modifier = Modifier.size(SmallIconSize),
                        )
                    },
                )
            }
            if (state.suggestedTags.isNotEmpty()) {
                SuggestedLabel(Modifier.align(Alignment.CenterVertically))
            }
            state.suggestedTags.forEach { tag ->
                SuggestedTagChip(
                    tag = tag,
                    onClick = { actions.onAddSuggested(tag.id) },
                    modifier = Modifier.align(Alignment.CenterVertically),
                )
            }
            AssistChip(
                onClick = actions.onAddTag,
                label = { Text(text = stringResource(R.string.edit_add_tag)) },
                leadingIcon = {
                    Icon(AkonIcons.Add, contentDescription = null, modifier = Modifier.size(SmallIconSize))
                },
            )
        }
    }
}

@Composable
private fun InfoLines(state: EditState) {
    val info = state.info
    if (!state.showTransactionIds || info == null) return
    Column {
        val created = info.createdAt
        Text(
            text =
            if (created != null) {
                stringResource(R.string.edit_info_added, info.id, infoText(created))
            } else {
                stringResource(R.string.edit_info_id, info.id)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        info.updatedAt?.let {
            Text(
                text = stringResource(R.string.edit_info_changed, infoText(it)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
