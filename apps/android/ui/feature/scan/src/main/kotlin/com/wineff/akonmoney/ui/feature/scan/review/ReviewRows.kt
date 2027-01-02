package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.ScanRowFlag
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.isPayeeSet
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.NewTagChip
import com.wineff.akonmoney.ui.core.components.SuggestedTagChip
import com.wineff.akonmoney.ui.core.components.TagChipIcon
import com.wineff.akonmoney.ui.core.components.suggestedReasonText
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.scan.R
import com.wineff.akonmoney.ui.core.R as CoreR

private val BoxShape = RoundedCornerShape(12.dp)
private val BadgeShape = RoundedCornerShape(6.dp)
private val ClearSize = 48.dp
private val ClearIconSize = 18.dp
private val AmountShape = RoundedCornerShape(6.dp)
private val AmountPadding = 4.dp
private val DottedStroke = 1.dp
private val DottedGap = 2.dp
private val SymbolWidth = 28.dp
private val AmountTouchTarget = 48.dp
private val MenuMinWidth = 280.dp
private const val SKIPPED_ALPHA = 0.6f
private const val UNCHECKED_ALPHA = 0.75f

@Stable
class ReviewRowActions(
    val onOpen: (Long) -> Unit = {},
    val onLongPress: (Long) -> Unit = {},
    val onToggleSelected: (Long) -> Unit = {},
    val onToggleIncluded: (Long) -> Unit = {},
    val onTag: (Long) -> Unit = {},
    val onAccept: (Long) -> Unit = {},
    val onDismissSuggestion: (Long) -> Unit = {},
    val onDismissSuggestedTag: (Long, Long) -> Unit = { _, _ -> },
    val onRemoveTags: (Long) -> Unit = {},
    val onNewTag: (Long) -> Unit = {},
    val onSkip: (Long) -> Unit = {},
    val onKeep: (Long) -> Unit = {},
    val onDelete: (Long) -> Unit = {},
    val onCurrency: (Long) -> Unit = {},
    val menu: CurrencyMenuActions = CurrencyMenuActions(),
)

@Stable
class CurrencyMenuActions(
    val onPick: (String) -> Unit = {},
    val onAll: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
fun ReviewRowItem(
    row: ReviewRowUi,
    selecting: Boolean,
    highlighted: Boolean,
    actions: ReviewRowActions,
    menu: List<CurrencyChoice>? = null,
    container: Color = MaterialTheme.colorScheme.background,
) {
    val skipped = row.duplicate?.choice == DuplicateChoice.Skipped
    val background by animateColorAsState(
        if (highlighted) MaterialTheme.colorScheme.secondaryContainer else container,
        label = HIGHLIGHT_LABEL,
    )
    val label = rowLabel(row)
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .background(background)
            .combinedClickable(
                onClick = { if (selecting) actions.onToggleSelected(row.id) else actions.onOpen(row.id) },
                onLongClick = { actions.onLongPress(row.id) },
            ).semantics { contentDescription = label }
            .padding(horizontal = MaterialTheme.padding.small, vertical = MaterialTheme.padding.small)
            .testTag(TestTags.SCAN_REVIEW_ROW_PREFIX + row.id),
        verticalAlignment = Alignment.Top,
    ) {
        Checkbox(
            checked = if (selecting) row.selected else row.included,
            onCheckedChange = {
                if (selecting) actions.onToggleSelected(row.id) else actions.onToggleIncluded(row.id)
            },
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_CHECK_PREFIX + row.id),
        )
        Column(
            modifier =
            Modifier
                .weight(1f)
                .padding(end = MaterialTheme.padding.small)
                .alpha(
                    if (skipped) {
                        SKIPPED_ALPHA
                    } else if (row.included) {
                        1f
                    } else {
                        UNCHECKED_ALPHA
                    },
                ),
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.extraSmall),
        ) {
            TitleLine(row, skipped, selecting, actions, menu)
            CurrencyLines(row)
            MetaLine(row)
            if (row.flag != null && row.flag != ScanRowFlag.VatInside) WarmText(stringResource(flagText(row.flag)))
            if (row.flag == ScanRowFlag.VatInside) VatLine(row, actions)
            TagLine(row, selecting, actions)
            row.duplicate?.let { DuplicateBox(row.id, it, actions) }
        }
    }
}

@Composable
private fun TitleLine(
    row: ReviewRowUi,
    skipped: Boolean,
    selecting: Boolean,
    actions: ReviewRowActions,
    menu: List<CurrencyChoice>?,
) {
    Layout(content = {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = row.title.ifBlank { stringResource(R.string.review_no_note) },
                style = MaterialTheme.typography.bodyLarge,
                color = if (row.title.isBlank()) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                textDecoration = if (skipped) TextDecoration.LineThrough else null,
            )
            kindLabel(row.kind)?.let { Badge(stringResource(it)) }
        }
        Box(modifier = Modifier.padding(start = MaterialTheme.padding.small)) {
            Amount(row, skipped, onClick = {
                if (selecting) actions.onToggleSelected(row.id) else actions.onCurrency(row.id)
            })
            CurrencyMenu(menu, actions.menu)
        }
    }, measurePolicy = TitleAndAmount)
}

private val TitleAndAmount = MeasurePolicy { measurables, constraints ->
    val loose = constraints.copy(minWidth = 0, minHeight = 0)
    val amount = measurables[1].measure(loose)
    val width = constraints.maxWidth
    val room = (width - amount.width).coerceAtLeast(0)
    val beside = measurables[0].minIntrinsicWidth(Constraints.Infinity) <= room
    val title = measurables[0].measure(if (beside) loose.copy(maxWidth = room) else loose)
    val height = if (beside) maxOf(title.height, amount.height) else title.height + amount.height
    layout(width, height) {
        title.place(0, 0)
        amount.place(width - amount.width, if (beside) 0 else title.height)
    }
}

@Composable
private fun Amount(row: ReviewRowUi, skipped: Boolean, onClick: () -> Unit) {
    val warn = MaterialTheme.akonColors.warn
    val unsure = row.unsureDollar || row.unsureInherited || row.unsureMain || row.unsureUnrated
    val description = stringResource(R.string.review_currency_amount, row.amountText)
    Box(
        modifier =
        Modifier
            .touchTarget(AmountTouchTarget, AmountPadding)
            .clip(AmountShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(TestTags.SCAN_REVIEW_AMOUNT_PREFIX + row.id)
            .wrapContentSize(Alignment.Center),
    ) {
        Text(
            text = row.amountText,
            style = MaterialTheme.typography.bodyLarge,
            color = if (unsure) warn else Color.Unspecified,
            textDecoration = if (skipped) TextDecoration.LineThrough else null,
            modifier = if (unsure) Modifier.dottedUnderline(warn) else Modifier,
        )
    }
}

private fun Modifier.touchTarget(min: Dp, inset: Dp): Modifier = layout { measurable, constraints ->
    val textWidth = measurable.maxIntrinsicWidth(Constraints.Infinity)
    val textHeight = measurable.minIntrinsicHeight(textWidth)
    val width = maxOf(textWidth + inset.roundToPx() * 2, min.roundToPx())
    val height = maxOf(textHeight, min.roundToPx())
    val placeable = measurable.measure(Constraints.fixed(width, height))
    layout(textWidth.coerceAtMost(constraints.maxWidth), textHeight.coerceAtMost(constraints.maxHeight)) {
        placeable.place((textWidth - width) / 2, (textHeight - height) / 2)
    }
}

private fun Modifier.dottedUnderline(color: Color): Modifier = drawBehind {
    val y = size.height - DottedStroke.toPx()
    drawLine(
        color = color,
        start = Offset(0f, y),
        end = Offset(size.width, y),
        strokeWidth = DottedStroke.toPx(),
        pathEffect = PathEffect.dashPathEffect(floatArrayOf(DottedStroke.toPx(), DottedGap.toPx())),
    )
}

@Composable
private fun CurrencyMenu(choices: List<CurrencyChoice>?, actions: CurrencyMenuActions) {
    DropdownMenu(
        expanded = choices != null,
        onDismissRequest = actions.onDismiss,
        modifier = Modifier.widthIn(min = MenuMinWidth),
    ) {
        CurrencyMenuItems(choices.orEmpty(), actions)
    }
}

@Composable
fun CurrencyMenuItems(choices: List<CurrencyChoice>, actions: CurrencyMenuActions) {
    choices.forEach { choice ->
        DropdownMenuItem(
            text = {
                Column {
                    Text(text = choice.code, style = MaterialTheme.typography.bodyLarge)
                    choiceLabel(choice)?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            onClick = { actions.onPick(choice.code) },
            leadingIcon = {
                Text(
                    text = choice.symbol.trim(),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = SymbolWidth),
                )
            },
            trailingIcon = {
                if (choice.selected) Icon(AkonIcons.Check, contentDescription = null)
            },
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_CURRENCY_PREFIX + choice.code),
        )
    }
    HorizontalDivider()
    DropdownMenuItem(
        text = { Text(text = stringResource(R.string.review_currency_all)) },
        onClick = actions.onAll,
        leadingIcon = { Icon(AkonIcons.Search, contentDescription = null) },
        modifier = Modifier.testTag(TestTags.SCAN_REVIEW_ALL_CURRENCIES),
    )
}

@Composable
internal fun choiceLabel(choice: CurrencyChoice): String? = when (choice.kind) {
    CurrencyChoiceKind.Found -> stringResource(R.string.review_currency_found)
    CurrencyChoiceKind.Main -> stringResource(R.string.review_currency_main)
    CurrencyChoiceKind.Recent -> stringResource(R.string.review_currency_recent)
    CurrencyChoiceKind.MostUsedDollar -> stringResource(R.string.review_currency_most_used_dollar)
    CurrencyChoiceKind.Dollar -> stringResource(DOLLAR_NAMES[choice.code] ?: R.string.review_dollar)
    CurrencyChoiceKind.None -> null
}

private val DOLLAR_NAMES: Map<String, Int> =
    mapOf(
        "USD" to R.string.review_dollar_usd,
        "SGD" to R.string.review_dollar_sgd,
        "AUD" to R.string.review_dollar_aud,
        "HKD" to R.string.review_dollar_hkd,
        "CAD" to R.string.review_dollar_cad,
        "NZD" to R.string.review_dollar_nzd,
        "TWD" to R.string.review_dollar_twd,
    )

@Composable
private fun CurrencyLines(row: ReviewRowUi) {
    val locale = currentLocale()
    when (val conversion = row.conversion) {
        is RowConversion.Exact -> SubtleText(stringResource(R.string.review_rate_exact, conversion.mainText))

        is RowConversion.AtRate -> {
            val day = conversion.rateDate
            SubtleText(
                if (day == null) {
                    stringResource(R.string.review_rate_today, conversion.mainText)
                } else {
                    stringResource(
                        R.string.review_rate_on,
                        conversion.mainText,
                        DateFormats.format(day, DateSkeleton.Day, locale),
                    )
                },
            )
        }

        is RowConversion.NoRate -> WarmText(stringResource(R.string.review_rate_missing, conversion.currencyCode))

        null -> Unit
    }
    if (row.unsureDollar) WarmText(stringResource(R.string.review_unsure_dollar))
    if (row.unsureInherited) WarmText(stringResource(R.string.review_unsure_inherited))
    if (row.unsureMain) WarmText(stringResource(R.string.review_unsure_main))
    if (row.unsureUnrated) WarmText(stringResource(R.string.review_unsure_unrated))
}

@Composable
private fun Badge(text: String) {
    Surface(shape = BadgeShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.small),
        )
    }
}

@Composable
private fun MetaLine(row: ReviewRowUi) {
    val locale = currentLocale()
    val day = DateFormats.format(row.date, DateSkeleton.DayYear, locale)
    when {
        row.dateGuess -> WarmText(stringResource(R.string.review_no_date, day))
        row.showDate -> SubtleText(day)
    }
    if (row.noteShortened) SubtleText(stringResource(R.string.review_note_shortened))
}

@Composable
private fun TagLine(row: ReviewRowUi, selecting: Boolean, actions: ReviewRowActions) {
    if (row.flag == ScanRowFlag.VatInside && !row.included) return
    val act = { action: (Long) -> Unit -> { if (!selecting) action(row.id) } }
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        when {
            row.tags.isEmpty() && row.newTag != null -> {
                NewTagChip(
                    name = row.newTag,
                    onClick = act(actions.onNewTag),
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_NEW_TAG_PREFIX + row.id),
                )
                TextButton(
                    onClick = act(actions.onTag),
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_TAG_PREFIX + row.id),
                ) { Text(text = stringResource(CoreR.string.tag_pick)) }
            }

            row.tags.isEmpty() ->
                AssistChip(
                    onClick = act(actions.onTag),
                    label = { Text(text = stringResource(R.string.review_add_tag)) },
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_TAG_PREFIX + row.id),
                )

            row.suggested && (row.tags.size > 1 || row.reason?.isPayeeSet == true) ->
                SuggestedSet(row, selecting, actions)

            row.suggested -> SuggestedTags(row, act(actions.onAccept), act(actions.onDismissSuggestion))

            else -> {
                row.tags.forEach { tag ->
                    FilterChip(
                        selected = true,
                        onClick = act(actions.onTag),
                        label = { Text(text = tag.name) },
                        leadingIcon = { TagChipIcon(tag) },
                        modifier = Modifier.testTag(TestTags.SCAN_REVIEW_TAG_PREFIX + row.id),
                    )
                }
                ClearButton(
                    description = stringResource(CoreR.string.tag_remove_tags),
                    onClick = act(actions.onRemoveTags),
                    tag = TestTags.SCAN_REVIEW_DISMISS_PREFIX + row.id,
                )
            }
        }
    }
}

@Composable
private fun SuggestedTags(row: ReviewRowUi, onAccept: () -> Unit, onDismiss: () -> Unit) {
    row.tags.forEach { tag ->
        SuggestedTagChip(
            tag = tag,
            onClick = onAccept,
            modifier = Modifier.testTag(TestTags.SCAN_REVIEW_TAG_PREFIX + row.id),
        )
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        row.reason?.let { SubtleText(suggestedReasonText(it), Modifier.weight(1f, fill = false)) }
        ClearButton(
            description = stringResource(CoreR.string.tag_dismiss_suggestion),
            onClick = onDismiss,
            tag = TestTags.SCAN_REVIEW_DISMISS_PREFIX + row.id,
        )
    }
}

@Composable
private fun SuggestedSet(row: ReviewRowUi, selecting: Boolean, actions: ReviewRowActions) {
    row.tags.forEach { tag ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            SuggestedTagChip(
                tag = tag,
                onClick = { if (!selecting) actions.onAccept(row.id) },
                modifier = Modifier.testTag(TestTags.SCAN_REVIEW_TAG_PREFIX + row.id),
            )
            ClearButton(
                description = stringResource(CoreR.string.tag_dismiss_suggested_tag, tag.name),
                onClick = { if (!selecting) actions.onDismissSuggestedTag(row.id, tag.id) },
                tag =
                TestTags.SCAN_REVIEW_DISMISS_TAG_PREFIX + row.id + TestTags.SCAN_REVIEW_DISMISS_TAG_SEPARATOR + tag.id,
            )
        }
    }
    row.reason?.let { SubtleText(suggestedReasonText(it)) }
}

@Composable
private fun ClearButton(description: String, onClick: () -> Unit, tag: String) {
    IconButton(onClick = onClick, modifier = Modifier.size(ClearSize).testTag(tag)) {
        Icon(
            imageVector = AkonIcons.Close,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(ClearIconSize),
        )
    }
}

@Composable
private fun VatLine(row: ReviewRowUi, actions: ReviewRowActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SubtleText(
            stringResource(if (row.included) R.string.review_vat_in else R.string.review_vat_out),
            Modifier.weight(1f),
        )
        TextButton(onClick = { actions.onToggleIncluded(row.id) }) {
            Text(
                text = stringResource(if (row.included) R.string.review_vat_leave_out else R.string.review_vat_include),
            )
        }
    }
}

@Composable
private fun DuplicateBox(id: Long, duplicate: DuplicateUi, actions: ReviewRowActions) {
    val skipped = duplicate.choice == DuplicateChoice.Skipped
    val text = duplicateText(duplicate, skipped)
    Surface(
        shape = BoxShape,
        color = MaterialTheme.akonColors.warn.copy(alpha = WARM_ALPHA),
        contentColor = MaterialTheme.akonColors.warn,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(MaterialTheme.padding.small)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
            )
            Row {
                if (!skipped) {
                    TextButton(
                        onClick = { actions.onSkip(id) },
                        modifier = Modifier.testTag(TestTags.SCAN_REVIEW_SKIP_PREFIX + id),
                    ) { Text(text = stringResource(R.string.review_skip)) }
                }
                TextButton(
                    onClick = { actions.onKeep(id) },
                    modifier = Modifier.testTag(TestTags.SCAN_REVIEW_KEEP_PREFIX + id),
                ) { Text(text = stringResource(R.string.review_keep_both)) }
            }
        }
    }
}

@Composable
private fun duplicateText(duplicate: DuplicateUi, skipped: Boolean): String {
    val expense = duplicate.expense
    if (expense == null) {
        val photo = duplicate.photoNumber ?: 0
        return stringResource(
            if (skipped) R.string.review_duplicate_batch_skipped else R.string.review_duplicate_batch,
            photo,
        )
    }
    val note = expense.notes.ifBlank { stringResource(R.string.review_duplicate_no_note) }
    val day = DateFormats.format(expense.spentOn, DateSkeleton.Day, currentLocale())
    return stringResource(
        if (skipped) R.string.review_duplicate_skipped else R.string.review_duplicate,
        note,
        expense.amountDisplay,
        day,
    )
}

@Composable
private fun WarmText(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.akonColors.warn)
}

@Composable
private fun SubtleText(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
private fun rowLabel(row: ReviewRowUi): String {
    val parts = mutableListOf(row.title.ifBlank { stringResource(R.string.review_no_note) }, row.amountText)
    row.tags.forEach { parts += it.name }
    row.reason?.takeIf { row.suggested }?.let { parts += suggestedReasonText(it) }
    row.newTag?.takeIf { row.tags.isEmpty() }?.let { parts += stringResource(CoreR.string.tag_new, it) }
    row.flag?.takeIf { it != ScanRowFlag.VatInside }?.let { parts += stringResource(flagText(it)) }
    return parts.joinToString(NOTE_DOT)
}

private fun kindLabel(kind: ScanRowKind): Int? = when (kind) {
    ScanRowKind.Tax -> R.string.review_kind_tax
    ScanRowKind.Service -> R.string.review_kind_service
    ScanRowKind.Item -> null
}

internal fun flagText(flag: ScanRowFlag): Int = when (flag) {
    ScanRowFlag.AboveTotal -> R.string.review_flag_above_total
    ScanRowFlag.MaybeBalance -> R.string.review_flag_balance
    ScanRowFlag.MaybeCredit -> R.string.review_flag_credit
    ScanRowFlag.MaybeSummary -> R.string.review_flag_summary
    ScanRowFlag.MaybeDuplicateLine -> R.string.review_flag_duplicate_line
    ScanRowFlag.UnparsedLine -> R.string.review_flag_unparsed
    ScanRowFlag.VatInside -> R.string.review_vat_out
    ScanRowFlag.MoneyReceived -> R.string.review_flag_received
    ScanRowFlag.TransferFailed -> R.string.review_flag_failed
    ScanRowFlag.NotCompleted -> R.string.review_flag_not_completed
    ScanRowFlag.FractionNotHeld -> R.string.review_flag_fraction
}

private const val HIGHLIGHT_LABEL = "highlight"
