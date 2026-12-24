package com.wineff.akonmoney.ui.feature.insights.momentum

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.AmountText
import com.wineff.akonmoney.ui.core.components.tagpicker.SelectedTagChips
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerSheet
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.insights.HintText
import com.wineff.akonmoney.ui.feature.insights.InsightsConstants
import com.wineff.akonmoney.ui.feature.insights.NameAmountRow
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.LocalDate

private val SheetHorizontal = 20.dp
private val SheetVertical = 16.dp
private val ChartHeight = 136.dp
private val RowVertical = 8.dp
private val SectionTop = 12.dp
private val ChipIconSize = 18.dp
private val LegendGap = 12.dp
private val RowGap = 12.dp
private const val MODE_COUNT = 2
private const val CUSTOM_INDEX = 1

@Composable
internal fun EventSheet(purchase: PurchaseUi, today: LocalDate?, actions: MomentumActions) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        EventSheetContent(purchase, today, actions.onOpenExpense)
    }
}

@Composable
internal fun EventSheetContent(purchase: PurchaseUi, today: LocalDate?, onOpenExpense: (Long) -> Unit) {
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheetHorizontal, vertical = SheetVertical)
            .testTag(TestTags.MOMENTUM_SHEET),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        NameAmountRow(
            name = { Text(text = purchase.tag.name, style = MaterialTheme.typography.titleLarge) },
            amount = { Text(text = purchase.amount, style = MaterialTheme.typography.titleLarge) },
        )
        HintText(
            if (purchase.tagNames.size <= 1) {
                longDate(purchase.date)
            } else {
                stringResource(
                    R.string.momentum_sheet_date_tags,
                    longDate(purchase.date),
                    purchase.tagNames.joinToString(InsightsConstants.LIST_SEPARATOR),
                )
            },
        )
        SheetChart(purchase, today)
        SheetRows(purchase, today)
        OutlinedButton(
            onClick = { onOpenExpense(purchase.id) },
            modifier = Modifier.fillMaxWidth().padding(top = SectionTop).testTag(TestTags.MOMENTUM_OPEN_EXPENSE),
        ) { Text(text = stringResource(R.string.momentum_open_expense)) }
    }
}

@Composable
private fun SheetChart(purchase: PurchaseUi, today: LocalDate?) {
    val colors = momentumColors()
    val first = purchase.date.minusDays(purchase.windowDays.toLong())
    val last = purchase.date.plusDays(purchase.windowDays.toLong())
    DayBars(
        purchase = purchase,
        chart = true,
        height = ChartHeight,
        description =
        stringResource(
            R.string.momentum_chart_description,
            shortDate(first, today),
            shortDate(last, today),
            shortDate(purchase.date, today),
        ),
        modifier = Modifier.padding(top = SectionTop).testTag(TestTags.MOMENTUM_SHEET_CHART),
    )
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        AxisLabel(shortDate(first, today))
        AxisLabel(shortDate(purchase.date, today))
        AxisLabel(shortDate(last, today))
    }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(LegendGap),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
    ) {
        LegendSwatch(colors.buy, stringResource(R.string.momentum_legend_purchase))
        LegendDiamond(colors.other, stringResource(R.string.momentum_legend_other_short))
        LegendDashed(colors.line, stringResource(R.string.momentum_legend_normal_amount, purchase.normalDay))
    }
}

@Composable
private fun SheetRows(purchase: PurchaseUi, today: LocalDate?) {
    SheetRow(stringResource(R.string.momentum_sheet_before, purchase.windowDays)) {
        AmountText(text = purchase.beforeTotal)
    }
    SheetRow(
        label =
        stringResource(
            if (purchase.stillCounting) R.string.momentum_sheet_after_so_far else R.string.momentum_sheet_after,
            purchase.windowDays,
        ),
        note = leavesOutNote(purchase),
    ) { AmountText(text = purchase.afterTotal) }
    SheetRow(stringResource(R.string.momentum_sheet_normal_week)) { AmountText(text = purchase.normalWeek) }
    SheetRow(stringResource(R.string.momentum_sheet_vs), sideBySide = true) { RatioPill(purchase, exact = true) }
    val mark = momentumColors().other
    purchase.others.forEach { other ->
        SheetRow(
            label =
            stringResource(
                R.string.momentum_sheet_other,
                shortDate(other.date, today),
                other.tag.name.replace(MomentumConstants.SPACE, MomentumConstants.NO_BREAK_SPACE),
            ),
            note = stringResource(R.string.momentum_sheet_other_note),
            mark = mark,
        ) { AmountText(text = other.amount) }
    }
}

@Composable
private fun leavesOutNote(purchase: PurchaseUi): String? = when (purchase.others.size) {
    0 -> null
    1 -> stringResource(R.string.momentum_sheet_leaves_out_one, purchase.othersTotal)
    else -> stringResource(R.string.momentum_sheet_leaves_out, purchase.others.size, purchase.othersTotal)
}

@Composable
private fun AxisLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SheetRow(
    label: String,
    note: String? = null,
    mark: Color? = null,
    sideBySide: Boolean = false,
    value: @Composable () -> Unit,
) {
    val markText = stringResource(R.string.momentum_other_mark_prefix)
    val text =
        buildAnnotatedString {
            mark?.let { withStyle(SpanStyle(color = it)) { append(markText) } }
            append(label)
        }
    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (sideBySide) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = RowVertical),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(RowGap),
            ) {
                SheetLabel(text, Modifier.weight(1f))
                value()
            }
        } else {
            NameAmountRow(
                modifier = Modifier.padding(vertical = RowVertical),
                name = { SheetLabel(text) },
                amount = { value() },
            )
        }
        note?.let { HintText(it, Modifier.padding(bottom = RowVertical)) }
    }
}

@Composable
private fun SheetLabel(text: AnnotatedString, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun AdjustSheet(adjust: AdjustUi, range: InsightsRange, actions: MomentumActions) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        AdjustSheetContent(adjust, range, actions)
    }
}

@Composable
internal fun AdjustSheetContent(adjust: AdjustUi, range: InsightsRange, actions: MomentumActions) {
    val period = periodPhrase(range)
    Column(
        modifier =
        Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = SheetHorizontal, vertical = SheetVertical)
            .testTag(TestTags.MOMENTUM_ADJUST),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(text = stringResource(R.string.momentum_adjust_title), style = MaterialTheme.typography.titleLarge)
        Text(
            text = stringResource(R.string.momentum_big_is),
            modifier = Modifier.padding(top = SectionTop),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        ModeToggle(adjust.custom, actions.onCustom)
        if (!adjust.custom) HintText(autoNote(adjust, period))
        AmountField(adjust, actions)
        adjust.count?.let { HintText(pluralStringResource(R.plurals.momentum_count_note, it, it, period)) }
        LeftOutTags(adjust, actions)
        AdjustButtons(adjust.canSave, actions)
    }
}

@Composable
private fun autoNote(adjust: AdjustUi, period: String): String = adjust.auto?.let {
    stringResource(R.string.momentum_auto_note, adjust.topPercent, period, adjust.floor, it)
} ?: stringResource(R.string.momentum_auto_note_pending, adjust.topPercent, period, adjust.floor)

@Composable
private fun LeftOutTags(adjust: AdjustUi, actions: MomentumActions) {
    Text(
        text = stringResource(R.string.momentum_left_out_title),
        modifier = Modifier.padding(top = SectionTop),
        style = MaterialTheme.typography.titleSmall,
    )
    HintText(stringResource(R.string.momentum_left_out_hint))
    SelectedTagChips(
        picked = adjust.excluded,
        onRemove = actions.onRemoveExcluded,
        chipTestTagPrefix = TestTags.MOMENTUM_EXCLUDED_PREFIX,
    ) {
        AssistChip(
            onClick = actions.onAddTags,
            modifier = Modifier.testTag(TestTags.MOMENTUM_ADD_TAGS),
            label = { Text(text = stringResource(R.string.momentum_add_tags)) },
            leadingIcon = {
                Icon(AkonIcons.Add, contentDescription = null, modifier = Modifier.size(ChipIconSize))
            },
        )
    }
}

@Composable
private fun AdjustButtons(canSave: Boolean, actions: MomentumActions) {
    Row(
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min).padding(top = SectionTop),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        OutlinedButton(
            onClick = actions.onReset,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.MOMENTUM_RESET),
        ) { Text(text = stringResource(R.string.momentum_reset), textAlign = TextAlign.Center) }
        Button(
            onClick = actions.onDone,
            enabled = canSave,
            modifier = Modifier.weight(1f).fillMaxHeight().testTag(TestTags.MOMENTUM_DONE),
        ) { Text(text = stringResource(R.string.momentum_done), textAlign = TextAlign.Center) }
    }
}

@Composable
private fun ModeToggle(custom: Boolean, onCustom: (Boolean) -> Unit) {
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        listOf(R.string.momentum_mode_auto, R.string.momentum_mode_custom).forEachIndexed { index, title ->
            val isCustom = index == CUSTOM_INDEX
            SegmentedButton(
                selected = custom == isCustom,
                onClick = { onCustom(isCustom) },
                modifier = Modifier.fillMaxHeight().testTag(TestTags.MOMENTUM_MODE_PREFIX + index),
                shape = SegmentedButtonDefaults.itemShape(index = index, count = MODE_COUNT),
            ) { Text(text = stringResource(title), textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun AmountField(adjust: AdjustUi, actions: MomentumActions) {
    OutlinedTextField(
        value = adjust.shown,
        onValueChange = actions.onAmount,
        modifier = Modifier.fillMaxWidth().testTag(TestTags.MOMENTUM_AMOUNT),
        enabled = adjust.custom,
        singleLine = true,
        label = { Text(text = stringResource(R.string.momentum_amount)) },
        prefix = { Text(text = adjust.symbol) },
        isError = adjust.invalid,
        supportingText =
        adjust.error?.let { code ->
            {
                Text(
                    text =
                    if (code == ErrorCode.AmountNotPositive) {
                        stringResource(R.string.momentum_amount_error, adjust.zero)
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
internal fun PickerSheet(state: MomentumState, actions: MomentumActions) {
    TagPickerSheet(
        title = stringResource(R.string.momentum_left_out_title),
        groups = state.groups,
        state = state.picker ?: TagPickerState(emptyList()),
        actions = actions.picker,
    )
}
