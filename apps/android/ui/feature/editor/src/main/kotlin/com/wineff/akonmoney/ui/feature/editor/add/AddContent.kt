package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.ErrorScreen
import com.wineff.akonmoney.ui.core.components.SuggestedTagChip
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.amount
import com.wineff.akonmoney.ui.core.theme.amountLarge
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.DateChoice
import com.wineff.akonmoney.ui.feature.editor.Draft
import com.wineff.akonmoney.ui.feature.editor.KeypadKey
import com.wineff.akonmoney.ui.feature.editor.NoteField
import com.wineff.akonmoney.ui.feature.editor.R
import com.wineff.akonmoney.ui.feature.editor.RepeatChip
import com.wineff.akonmoney.ui.feature.editor.RepeatItem
import com.wineff.akonmoney.ui.feature.editor.SuggestedLabel
import com.wineff.akonmoney.ui.feature.editor.TagChip
import com.wineff.akonmoney.ui.feature.editor.amountMedium
import com.wineff.akonmoney.ui.feature.editor.conversionColor
import com.wineff.akonmoney.ui.feature.editor.conversionText
import com.wineff.akonmoney.ui.feature.editor.shortDateText
import com.wineff.akonmoney.ui.feature.editor.timeText

private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val HandleShape = RoundedCornerShape(2.dp)
private val ChipSpacing = 8.dp
private val SectionSpacing = 8.dp
private val CursorWidth = 2.dp
private const val EXPRESSION_SHRINK_LENGTH = 8

@Stable
class AddActions(
    val onKey: (KeypadKey) -> Unit = {},
    val onCurrency: () -> Unit = {},
    val onExpand: () -> Unit = {},
    val onToday: () -> Unit = {},
    val onYesterday: () -> Unit = {},
    val onPickDate: () -> Unit = {},
    val onPickTime: () -> Unit = {},
    val onToggleTag: (Long) -> Unit = {},
    val onAllTags: () -> Unit = {},
    val onNote: (String) -> Unit = {},
    val onRepeat: (RepeatItem) -> Unit = {},
    val onEditRate: () -> Unit = {},
    val onSave: () -> Unit = {},
    val onRetry: () -> Unit = {},
)

@Composable
fun AddContent(state: AddState, actions: AddActions, modifier: Modifier = Modifier, error: String? = null) {
    if (state.load == LoadState.Error) {
        ErrorScreen(actions.onRetry, modifier)
    } else {
        AddForm(state, actions, modifier, error)
    }
}

@Composable
private fun AddForm(state: AddState, actions: AddActions, modifier: Modifier, error: String?) {
    val draft = state.draft ?: return
    val main = state.main ?: return
    val noteFocus = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.ADD_SHEET)
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = MaterialTheme.padding.medium),
    ) {
        Box(
            modifier =
            Modifier
                .align(Alignment.CenterHorizontally)
                .padding(vertical = MaterialTheme.padding.small)
                .size(HandleWidth, HandleHeight)
                .background(MaterialTheme.colorScheme.onSurfaceVariant, HandleShape),
        )
        AmountHeader(draft, main, actions)
        ResultLines(state, draft, main, actions, error)
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(SectionSpacing),
        ) {
            DateRow(state, draft, actions)
            TagsRow(state, draft, actions)
            NoteField(
                note = draft.note,
                onNote = actions.onNote,
                modifier = Modifier.fillMaxWidth().focusRequester(noteFocus).testTag(TestTags.ADD_NOTE),
                leadingIcon = true,
            )
            if (state.recent.isNotEmpty()) RepeatRow(state.recent, actions)
            Spacer(modifier = Modifier.height(SectionSpacing))
        }
        if (!WindowInsets.isImeVisible) {
            Keypad(
                canSave = state.canSave,
                onKey = { key ->
                    focusManager.clearFocus()
                    actions.onKey(key)
                },
                onNote = { noteFocus.requestFocus() },
                onSave = actions.onSave,
            )
        }
    }
}

@Composable
private fun AmountHeader(draft: Draft, main: Currency, actions: AddActions) {
    val foreign = draft.currency.code != main.code
    val style =
        if (draft.expression.length > EXPRESSION_SHRINK_LENGTH) {
            MaterialTheme.typography.amountMedium
        } else {
            MaterialTheme.typography.amountLarge
        }
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (foreign) {
            FilterChip(
                selected = true,
                onClick = actions.onCurrency,
                modifier = Modifier.testTag(TestTags.ADD_CURRENCY),
                label = { Text(text = draft.currency.code) },
                trailingIcon = { Icon(AkonIcons.ExpandMore, contentDescription = null) },
            )
        } else {
            Text(
                text = draft.currency.symbol,
                modifier = Modifier.clickable(onClick = actions.onCurrency).testTag(TestTags.ADD_CURRENCY),
                style = style,
            )
        }
        ExpressionText(draft.expression, style, Modifier.weight(1f), alignEnd = foreign)
        IconButton(onClick = actions.onExpand, modifier = Modifier.testTag(TestTags.ADD_EXPAND)) {
            Icon(AkonIcons.OpenInFull, contentDescription = stringResource(R.string.editor_expand))
        }
    }
}

@Composable
private fun ExpressionText(expression: String, style: TextStyle, modifier: Modifier, alignEnd: Boolean) {
    Row(
        modifier = modifier,
        horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = expression.ifEmpty { stringResource(R.string.editor_amount_placeholder) },
            modifier = Modifier.weight(1f, fill = false).testTag(TestTags.ADD_EXPRESSION),
            style = style,
            color =
            if (expression.isEmpty()) {
                MaterialTheme.colorScheme.onSurfaceVariant
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            maxLines = 1,
            overflow = TextOverflow.StartEllipsis,
        )
        Box(
            modifier =
            Modifier
                .padding(start = MaterialTheme.padding.extraSmall)
                .size(CursorWidth, MaterialTheme.padding.extraLarge)
                .background(MaterialTheme.colorScheme.primary),
        )
    }
}

@Composable
private fun ResultLines(state: AddState, draft: Draft, main: Currency, actions: AddActions, error: String?) {
    val amount = state.amount
    Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (state.showResult && amount is AmountPreview.Value) {
            Text(
                text = stringResource(R.string.editor_result, amount.display),
                modifier = Modifier.testTag(TestTags.ADD_RESULT),
                style = MaterialTheme.typography.amount,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        state.conversion?.let { conversion ->
            Row(
                modifier = Modifier.clickable(onClick = actions.onEditRate),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = conversionText(conversion, draft.currency, main),
                    style = MaterialTheme.typography.amount,
                    color = conversionColor(conversion),
                )
                Spacer(modifier = Modifier.width(MaterialTheme.padding.extraSmall))
                Icon(
                    AkonIcons.Edit,
                    contentDescription = stringResource(R.string.editor_edit_rate),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(MaterialTheme.padding.medium),
                )
            }
        }
        val message = error ?: (amount as? AmountPreview.Invalid)?.takeIf { state.showResult }?.let {
            stringResource(R.string.editor_invalid_amount)
        }
        if (message != null) {
            Text(text = message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
        }
        Spacer(modifier = Modifier.height(SectionSpacing))
    }
}

@Composable
private fun DateRow(state: AddState, draft: Draft, actions: AddActions) {
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
    ) {
        FilterChip(
            selected = state.dateChoice == DateChoice.Today,
            onClick = actions.onToday,
            label = { Text(text = stringResource(R.string.editor_today)) },
        )
        FilterChip(
            selected = state.dateChoice == DateChoice.Yesterday,
            onClick = actions.onYesterday,
            label = { Text(text = stringResource(R.string.editor_yesterday)) },
        )
        FilterChip(
            selected = state.dateChoice == DateChoice.Other,
            onClick = actions.onPickDate,
            label = {
                Text(
                    text =
                    if (state.dateChoice == DateChoice.Other) {
                        shortDateText(draft.date)
                    } else {
                        stringResource(R.string.editor_pick_date)
                    },
                )
            },
            leadingIcon = { Icon(AkonIcons.Event, contentDescription = null) },
        )
        FilterChip(
            selected = false,
            onClick = actions.onPickTime,
            label = { Text(text = timeText(draft.time)) },
            leadingIcon = { Icon(AkonIcons.Schedule, contentDescription = null) },
        )
    }
}

@Composable
private fun TagsRow(state: AddState, draft: Draft, actions: AddActions) {
    Column {
        SectionLabel(stringResource(R.string.editor_tags_most_used))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            state.chipTags.forEachIndexed { index, tag ->
                val suggested = tag.id in state.suggestedIds
                if (suggested && index == 0) SuggestedLabel()
                if (suggested && tag.id !in draft.tagIds) {
                    SuggestedTagChip(tag = tag, onClick = { actions.onToggleTag(tag.id) })
                } else {
                    TagChip(tag = tag, selected = tag.id in draft.tagIds, onClick = { actions.onToggleTag(tag.id) })
                }
            }
            AssistChip(
                onClick = actions.onAllTags,
                label = { Text(text = stringResource(R.string.editor_all_tags)) },
                leadingIcon = { Icon(AkonIcons.Add, contentDescription = null) },
            )
        }
    }
}

@Composable
private fun RepeatRow(recent: List<RepeatItem>, actions: AddActions) {
    Column {
        SectionLabel(stringResource(R.string.editor_repeat))
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(ChipSpacing),
        ) {
            recent.forEachIndexed { index, item ->
                RepeatChip(
                    item = item,
                    onClick = { actions.onRepeat(item) },
                    modifier = Modifier.testTag(TestTags.REPEAT_CHIP_PREFIX + index),
                )
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
