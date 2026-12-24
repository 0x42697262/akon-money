package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.SelectedTagChips
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.R

private val SheetHorizontal = 20.dp
private val SheetVertical = 16.dp
private val SectionTop = 12.dp
private val ChipIconSize = 18.dp
private const val MODE_COUNT = 2
private const val CUSTOM_INDEX = 1

@Composable
internal fun AdjustSheet(adjust: AdjustUi, actions: ImpulseActions) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        AdjustSheetContent(adjust, actions)
    }
}

@Composable
internal fun AdjustSheetContent(adjust: AdjustUi, actions: ImpulseActions) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheetHorizontal, vertical = SheetVertical)
            .testTag(TestTags.IMPULSE_ADJUST),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(text = stringResource(R.string.impulse_adjust_title), style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(R.string.impulse_small_is),
            modifier = Modifier.padding(top = SectionTop),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModeToggle(adjust.custom, actions.onCustom)
        if (!adjust.custom) HintText(autoNote(adjust))
        AmountField(adjust, actions)
        ChosenTags(adjust, actions)
        countNote(adjust)?.let { HintText(it, Modifier.testTag(TestTags.IMPULSE_COUNT_NOTE)) }
        AdjustButtons(adjust.canSave, actions)
    }
}

@Composable
private fun autoNote(adjust: AdjustUi): String = stringResource(
    R.string.impulse_auto_note,
    adjust.percentile,
    adjust.step,
    adjust.floor,
    adjust.cap,
    adjust.auto.orEmpty(),
)

@Composable
private fun countNote(adjust: AdjustUi): String? {
    val count = adjust.count
    val month = adjust.month
    return if (count != null && month != null) {
        pluralStringResource(R.plurals.impulse_count_note, count, count, monthName(month), adjust.rate.orEmpty())
    } else {
        null
    }
}

@Composable
private fun ChosenTags(adjust: AdjustUi, actions: ImpulseActions) {
    Text(
        text = stringResource(R.string.impulse_tags_title),
        modifier = Modifier.padding(top = SectionTop),
        style = MaterialTheme.typography.titleSmall,
    )
    HintText(stringResource(R.string.impulse_tags_hint))
    SelectedTagChips(
        picked = adjust.tags,
        onRemove = actions.onRemoveTag,
        chipTestTagPrefix = TestTags.IMPULSE_TAG_PREFIX,
    ) {
        AssistChip(
            onClick = actions.onAddTags,
            modifier = Modifier.testTag(TestTags.IMPULSE_ADD_TAGS),
            label = { Text(text = stringResource(R.string.impulse_add_tags)) },
            leadingIcon = {
                Icon(AkonIcons.Add, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
        )
    }
    if (adjust.noTags) {
        Text(
            text = stringResource(R.string.impulse_tags_error),
            modifier = Modifier.testTag(TestTags.IMPULSE_TAGS_ERROR),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

@Composable
private fun AdjustButtons(canSave: Boolean, actions: ImpulseActions) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = SectionTop),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        OutlinedButton(
            onClick = actions.onReset,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.IMPULSE_RESET),
        ) { Text(text = stringResource(R.string.impulse_reset), textAlign = TextAlign.Center) }
        Button(
            onClick = actions.onDone,
            enabled = canSave,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.IMPULSE_DONE),
        ) { Text(text = stringResource(R.string.impulse_done), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun ModeToggle(custom: Boolean, onCustom: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        listOf(R.string.impulse_mode_auto, R.string.impulse_mode_custom).forEachIndexed { index, title ->
            val isCustom = index == CUSTOM_INDEX
            SegmentedButton(
                selected = custom == isCustom,
                onClick = { onCustom(isCustom) },
                modifier = Modifier.fillMaxHeight().testTag(TestTags.IMPULSE_MODE_PREFIX + index),
                shape = SegmentedButtonDefaults.itemShape(index = index, count = MODE_COUNT),
            ) { Text(text = stringResource(title), textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun AmountField(adjust: AdjustUi, actions: ImpulseActions) {
    OutlinedTextField(
        value = adjust.shown,
        onValueChange = actions.onAmount,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.IMPULSE_AMOUNT),
        enabled = adjust.custom,
        singleLine = true,
        label = { Text(text = stringResource(R.string.impulse_amount)) },
        prefix = { Text(text = adjust.symbol) },
        isError = adjust.invalid,
        supportingText =
        adjust.error?.let { code ->
            {
                Text(
                    text =
                    if (code == ErrorCode.AmountNotPositive) {
                        stringResource(R.string.impulse_amount_error, adjust.zero)
                    } else {
                        errorMessage(code)
                    },
                )
            }
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { if (adjust.canSave) actions.onDone() }),
    )
}

@Composable
internal fun PickerSheet(state: ImpulseState, actions: ImpulseActions) {
    TagPickerSheet(
        title = stringResource(R.string.impulse_picker_title),
        groups = state.groups,
        state = state.picker ?: TagPickerState(emptyList()),
        actions = actions.picker,
    )
}
