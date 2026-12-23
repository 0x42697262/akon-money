package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.color.ColorMath
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.TagGlyph
import com.wineff.akonmoney.ui.core.components.tagColor
import com.wineff.akonmoney.ui.core.components.tagIcon
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.LocalMaterialSymbols
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.text.NumberFormat
import com.wineff.akonmoney.ui.core.R as CoreR

private val SectionSpacing = 16.dp
private val LabelSpacing = 8.dp
private val SwatchTarget = 48.dp
private val CustomRingWidth = 2.dp
private const val HUE_STOPS = 6
private const val FULL_TURN = 360f
private val SwatchSpacing = 4.dp
private val SelectedRingWidth = 3.dp
private val SelectedRingGap = 2.dp
private val CustomIconSize = 18.dp
private val SheetBottomPadding = 16.dp

@Composable
internal fun TagEditorSheet(
    form: TagForm,
    categories: List<CategoryInfo>,
    recentColors: List<String>,
    actions: TagsActions,
) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        TagEditorContent(form, categories, actions, recentColors = recentColors)
    }
}

@Composable
fun TagEditorContent(
    form: TagForm,
    categories: List<CategoryInfo>,
    actions: TagsActions,
    modifier: Modifier = Modifier,
    recentColors: List<String> = emptyList(),
) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.TAG_EDITOR)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = SheetBottomPadding),
        verticalArrangement = Arrangement.spacedBy(SectionSpacing),
    ) {
        EditorTitle(form, actions)
        NameField(form, actions)
        if (form.showId) IdField(form, actions)
        CategoryPicker(form, categories, actions)
        ColorPicker(form, recentColors, actions)
        IconRow(form, actions)
        TransferRow(form, actions)
        StoreError(form)
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = actions.onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
            Spacer(modifier = Modifier.padding(start = MaterialTheme.padding.small))
            Button(
                onClick = actions.onSave,
                enabled = !form.saving,
                modifier = Modifier.testTag(TestTags.TAG_EDITOR_SAVE),
            ) {
                Text(text = stringResource(R.string.tag_editor_save))
            }
        }
    }
}

@Composable
private fun EditorTitle(form: TagForm, actions: TagsActions) {
    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(if (form.isNew) R.string.tag_editor_new_title else R.string.tag_editor_edit_title),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.headlineSmall,
        )
        if (!form.isNew) {
            IconButton(onClick = actions.onAskDelete, modifier = Modifier.testTag(TestTags.TAG_EDITOR_DELETE)) {
                Icon(
                    imageVector = AkonIcons.Delete,
                    contentDescription = stringResource(R.string.tag_editor_delete),
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

@Composable
private fun NameField(form: TagForm, actions: TagsActions) {
    val error = form.error == TagFormError.NameRequired
    OutlinedTextField(
        value = form.name,
        onValueChange = { actions.onFormChange(form.copy(name = it)) },
        modifier = Modifier.fillMaxWidth().testTag(TestTags.TAG_EDITOR_NAME),
        label = { Text(text = stringResource(R.string.tag_editor_name)) },
        isError = error,
        supportingText =
        if (error) {
            { Text(text = stringResource(R.string.tag_error_name_required)) }
        } else {
            null
        },
        singleLine = true,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
    )
}

@Composable
private fun IdField(form: TagForm, actions: TagsActions) {
    val message =
        when (form.error) {
            TagFormError.IdRequired -> stringResource(R.string.tag_error_id_required)
            TagFormError.IdInvalid -> stringResource(R.string.tag_error_id_invalid)
            else -> null
        }
    OutlinedTextField(
        value = form.idText,
        onValueChange = { actions.onFormChange(form.copy(idText = it)) },
        modifier = Modifier.fillMaxWidth().testTag(TestTags.TAG_EDITOR_ID),
        label = { Text(text = stringResource(R.string.tag_editor_id)) },
        isError = message != null,
        supportingText = message?.let { { Text(text = it) } },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}

@Composable
private fun CategoryPicker(form: TagForm, categories: List<CategoryInfo>, actions: TagsActions) {
    Column(verticalArrangement = Arrangement.spacedBy(LabelSpacing)) {
        SectionLabel(stringResource(R.string.tag_editor_category))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(LabelSpacing)) {
            val choices =
                (categories.map { it.name } + form.category).distinct()
            choices.forEach { name ->
                val selected = form.newCategory == null && form.category == name
                FilterChip(
                    selected = selected,
                    onClick = { actions.onFormChange(form.copy(category = name, newCategory = null)) },
                    label = { Text(text = name) },
                    modifier = Modifier.testTag(TestTags.TAG_EDITOR_CATEGORY_PREFIX + name),
                    leadingIcon = if (selected) {
                        { Icon(AkonIcons.Check, contentDescription = null) }
                    } else {
                        null
                    },
                )
            }
            AssistChip(
                onClick = { actions.onFormChange(form.copy(newCategory = form.newCategory.orEmpty())) },
                label = { Text(text = stringResource(R.string.tag_editor_new_category)) },
                modifier = Modifier.testTag(TestTags.TAG_EDITOR_NEW_CATEGORY),
                leadingIcon = { Icon(AkonIcons.Add, contentDescription = null) },
            )
        }
        form.newCategory?.let { typed ->
            OutlinedTextField(
                value = typed,
                onValueChange = { actions.onFormChange(form.copy(newCategory = it)) },
                modifier = Modifier.fillMaxWidth().testTag(TestTags.TAG_EDITOR_NEW_CATEGORY_INPUT),
                label = { Text(text = stringResource(R.string.tag_editor_new_category_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
            )
        }
    }
}

@Composable
private fun ColorPicker(form: TagForm, recentColors: List<String>, actions: TagsActions) {
    val recents = recentColors.filterNot(::isPreset)
    val custom = !isPreset(form.color) && recents.none { it.equals(form.color, ignoreCase = true) }
    Column(verticalArrangement = Arrangement.spacedBy(LabelSpacing)) {
        SectionLabel(stringResource(R.string.tag_editor_color))
        SwatchRow {
            TagsConstants.PALETTE.forEach { hex ->
                ColorSwatch(form, hex, Modifier.testTag(TestTags.TAG_EDITOR_COLOR_PREFIX + hex), actions)
            }
            CustomSwatch(color = form.color.takeIf { custom }, selected = custom, onClick = actions.onOpenColorPicker)
        }
        if (recents.isNotEmpty()) {
            SectionLabel(stringResource(R.string.tag_editor_recent_colors))
            SwatchRow {
                recents.forEach { hex ->
                    ColorSwatch(form, hex, Modifier.testTag(TestTags.TAG_EDITOR_RECENT_COLOR_PREFIX + hex), actions)
                }
            }
        }
        if (form.customColor?.let(::isHexColor) == false) {
            Text(
                text = stringResource(R.string.tag_error_color_invalid),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }
}

@Composable
private fun SwatchRow(content: @Composable () -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(SwatchSpacing),
        verticalArrangement = Arrangement.spacedBy(SwatchSpacing),
    ) {
        content()
    }
}

@Composable
private fun ColorSwatch(form: TagForm, hex: String, modifier: Modifier, actions: TagsActions) {
    val rgb = ColorMath.parseHex(hex) ?: return
    Swatch(
        fill = tagColor(hex),
        ring = null,
        selected = hex.equals(form.color, ignoreCase = true),
        description = rgbDescription(rgb),
        modifier = modifier,
        onClick = { actions.onFormChange(form.copy(color = hex, customColor = null)) },
    ) {}
}

@Composable
private fun CustomSwatch(color: String?, selected: Boolean, onClick: () -> Unit) {
    val hues = remember { (0..HUE_STOPS).map { ColorMath.rgb(Hsv(it * FULL_TURN / HUE_STOPS, 1f, 1f)).toColor() } }
    val rgb = color?.let(ColorMath::parseHex)
    Swatch(
        fill = rgb?.toColor() ?: MaterialTheme.colorScheme.surfaceContainerHighest,
        ring = Brush.sweepGradient(hues),
        selected = selected,
        description =
        rgb?.let { stringResource(R.string.color_custom_description, rgbDescription(it)) }
            ?: stringResource(R.string.tag_editor_custom_color),
        modifier = Modifier.testTag(TestTags.TAG_EDITOR_CUSTOM_COLOR),
        onClick = onClick,
    ) {
        if (rgb == null) {
            Icon(
                imageVector = AkonIcons.Palette,
                contentDescription = null,
                modifier = Modifier.size(CustomIconSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Swatch(
    fill: Color,
    ring: Brush?,
    selected: Boolean,
    description: String,
    modifier: Modifier,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val selectedRing = MaterialTheme.colorScheme.onSurface
    Box(
        modifier =
        modifier
            .size(SwatchTarget)
            .clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description }
            .then(if (selected) Modifier.border(SelectedRingWidth, selectedRing, CircleShape) else Modifier)
            .padding(SelectedRingWidth + SelectedRingGap)
            .then(ring?.let { Modifier.border(CustomRingWidth, it, CircleShape) } ?: Modifier)
            .padding(if (ring != null) CustomRingWidth + SelectedRingGap else 0.dp)
            .background(color = fill, shape = CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

private fun isPreset(hex: String): Boolean = TagsConstants.PALETTE.any { it.equals(hex, ignoreCase = true) }

@Composable
private fun IconRow(form: TagForm, actions: TagsActions) {
    val chosen = form.icon?.let(LocalMaterialSymbols.current::symbolOf)
    val glyph = chosen?.let(TagGlyph::Symbol) ?: TagGlyph.Vector(tagIcon(form.name, form.category))
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable(onClick = actions.onOpenIconPicker)
            .testTag(TestTags.TAG_EDITOR_ICON),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        TagAvatar(color = tagColor(form.color), icon = glyph)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.tag_editor_icon), style = MaterialTheme.typography.titleMedium)
            Text(
                text = chosen?.label ?: stringResource(R.string.tag_editor_icon_automatic),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Icon(
            imageVector = AkonIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TransferRow(form: TagForm, actions: TagsActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .clickable { actions.onFormChange(form.copy(isTransfer = !form.isTransfer)) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = stringResource(R.string.tag_editor_transfer), style = MaterialTheme.typography.titleMedium)
            Text(
                text = stringResource(R.string.tag_editor_transfer_summary),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = form.isTransfer,
            onCheckedChange = { actions.onFormChange(form.copy(isTransfer = it)) },
            modifier = Modifier.testTag(TestTags.TAG_EDITOR_TRANSFER),
        )
    }
}

@Composable
private fun StoreError(form: TagForm) {
    val error = form.error as? TagFormError.Store ?: return
    Text(
        text = errorMessage(error.code),
        modifier = Modifier.testTag(TestTags.TAG_EDITOR_ERROR),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.error,
    )
}

@Composable
private fun SectionLabel(text: String) {
    Text(text = text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun DeleteTagDialog(form: TagForm, actions: TagsActions) {
    val uses = NumberFormat.getIntegerInstance(currentLocale()).format(form.uses)
    AlertDialog(
        onDismissRequest = actions.onCancelDelete,
        title = { Text(text = stringResource(R.string.tag_delete_title, form.name)) },
        text = {
            Text(
                text =
                if (form.uses == 0L) {
                    stringResource(R.string.tag_delete_unused)
                } else {
                    pluralStringResource(
                        R.plurals.tag_delete_used,
                        form.uses.coerceAtMost(Int.MAX_VALUE.toLong()).toInt(),
                        uses,
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = actions.onConfirmDelete, modifier = Modifier.testTag(TestTags.TAG_DELETE_CONFIRM)) {
                Text(text = stringResource(CoreR.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onCancelDelete) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
