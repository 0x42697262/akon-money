package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.LocalRowAppearance
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.emptyNoteLabel
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.format.FormatConstants
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

private val TagDotSize = 8.dp
private val ChipIconSize = 20.dp
private val ChipGlyphSize = 13.dp
private const val SHORT_DATE_PATTERN = "MMM d"
private const val INFO_PATTERN = "MMM d, HH:mm"

@Composable
internal fun TagChip(tag: Tag, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        modifier = modifier.testTag(TestTags.TAG_CHIP_PREFIX + tag.id),
        label = { Text(text = tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { TagChipIcon(tag) },
    )
}

@Composable
internal fun TagChipIcon(tag: Tag) {
    val color = tag.color()
    if (LocalRowAppearance.current.tagIcons == TagIconsMode.Off) {
        Box(modifier = Modifier.size(TagDotSize).background(color, CircleShape))
    } else {
        TagAvatar(
            color = color,
            icon = tag.glyph(),
            size = ChipIconSize,
            iconSize = ChipGlyphSize,
            tint = pillTextColor(color).color(),
        )
    }
}

@Composable
internal fun RepeatChip(item: RepeatItem, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = item.label
    val text =
        when (label) {
            is RepeatChipLabel.FirstTag -> stringResource(R.string.editor_repeat_item, label.tag.name, label.amount)

            is RepeatChipLabel.Note -> {
                val note =
                    label.note ?: LocalRowAppearance.current.emptyNoteLabel(stringResource(R.string.editor_no_note))
                note?.let { stringResource(R.string.editor_repeat_item, it, label.amount) } ?: label.amount
            }
        }
    AssistChip(
        onClick = onClick,
        modifier = modifier,
        label = { Text(text = text, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = {
            when (label) {
                is RepeatChipLabel.FirstTag -> TagChipIcon(label.tag)
                is RepeatChipLabel.Note -> Icon(AkonIcons.Replay, contentDescription = null)
            }
        },
    )
}

@Composable
internal fun ClickableField(
    label: String,
    value: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    trailingIcon: (@Composable () -> Unit)? = null,
) {
    Box(modifier = modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            label = { Text(text = label) },
            trailingIcon = trailingIcon,
        )
        Box(modifier = Modifier.matchParentSize().clickable(onClick = onClick))
    }
}

@Composable
internal fun NoteField(
    note: String,
    onNote: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String? = null,
    leadingIcon: Boolean = false,
) {
    OutlinedTextField(
        value = note,
        onValueChange = onNote,
        modifier = modifier,
        singleLine = true,
        label = label?.let { { Text(text = it) } },
        placeholder = if (label == null) {
            { Text(text = stringResource(R.string.editor_note_hint)) }
        } else {
            null
        },
        leadingIcon = if (leadingIcon) {
            { Icon(AkonIcons.Notes, contentDescription = null) }
        } else {
            null
        },
        trailingIcon = {
            Text(
                text = stringResource(R.string.editor_note_counter, note.length, EditorConstants.NOTE_MAX_LENGTH),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        keyboardOptions =
        KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
    )
}

@Composable
internal fun conversionText(conversion: Conversion, from: Currency, main: Currency): String = when {
    conversion.missing -> stringResource(R.string.editor_conversion_missing)

    conversion.mainAmount == null || conversion.rateText == null ->
        stringResource(R.string.editor_conversion_loading)

    else ->
        stringResource(R.string.editor_conversion, conversion.mainAmount, main.symbol, conversion.rateText, from.code)
            .let { if (conversion.pending) stringResource(R.string.editor_conversion_pending, it) else it }
}

internal val Typography.amountMedium: TextStyle
    @Composable
    get() = headlineSmall.copy(fontFamily = FontFamily.Monospace)

@Composable
internal fun conversionColor(conversion: Conversion): Color =
    if (conversion.missing) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant

@Composable
internal fun dayText(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(FormatConstants.DAY_PATTERN, currentLocale()))

@Composable
internal fun shortDateText(date: LocalDate): String =
    date.format(DateTimeFormatter.ofPattern(SHORT_DATE_PATTERN, currentLocale()))

@Composable
internal fun infoText(dateTime: OffsetDateTime): String =
    dateTime.format(DateTimeFormatter.ofPattern(INFO_PATTERN, currentLocale()))

internal fun timeText(time: LocalTime): String = time.format(DateTimeFormatter.ofPattern(EditorConstants.TIME_PATTERN))
