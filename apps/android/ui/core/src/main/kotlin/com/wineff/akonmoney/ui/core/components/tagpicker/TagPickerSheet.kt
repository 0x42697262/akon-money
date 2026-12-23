package com.wineff.akonmoney.ui.core.components.tagpicker

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.components.TagAvatar
import com.wineff.akonmoney.ui.core.components.TagChipIcon
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.components.glyph
import com.wineff.akonmoney.ui.core.components.row.color
import com.wineff.akonmoney.ui.core.components.row.pillTextColor
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding

private val PickerRowHeight = 56.dp
private val PickerAvatarSize = 36.dp
private val PickerGlyphSize = 20.dp
private val CheckSize = 24.dp
private val CheckGlyphSize = 16.dp
private val CheckBorder = 2.dp
private val ChipIconSize = 18.dp
private val PickerSpacing = 8.dp
private val SectionTopPadding = 12.dp

@Stable
class TagPickerActions(
    val onToggle: (Long) -> Unit = {},
    val onRemove: (Long) -> Unit = {},
    val onQuery: (String) -> Unit = {},
    val onCategory: (String?) -> Unit = {},
    val onDone: () -> Unit = {},
    val onDismiss: () -> Unit = {},
)

@Composable
fun TagPickerSheet(
    title: String,
    groups: List<TagGroup>,
    state: TagPickerState,
    actions: TagPickerActions,
    emptyLabel: String = stringResource(R.string.tag_picker_empty),
) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        TagPickerContent(title, groups, state, actions, emptyLabel = emptyLabel)
    }
}

@Composable
fun TagPickerContent(
    title: String,
    groups: List<TagGroup>,
    state: TagPickerState,
    actions: TagPickerActions,
    modifier: Modifier = Modifier,
    emptyLabel: String = stringResource(R.string.tag_picker_empty),
) {
    val sections = pickerSections(groups, state)
    val picked = pickedTags(groups, state)
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.TAG_PICKER)
            .padding(horizontal = MaterialTheme.padding.medium, vertical = MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(PickerSpacing),
    ) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            Button(onClick = actions.onDone, modifier = Modifier.testTag(TestTags.TAG_PICKER_DONE)) {
                Text(text = stringResource(R.string.tag_picker_done))
            }
        }
        OutlinedTextField(
            value = state.query,
            onValueChange = actions.onQuery,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.TAG_PICKER_SEARCH),
            singleLine = true,
            leadingIcon = { Icon(AkonIcons.Search, contentDescription = null) },
            placeholder = { Text(text = stringResource(R.string.tag_picker_search)) },
        )
        CategoryChips(pickerCategories(groups), state.category, actions.onCategory)
        if (picked.isNotEmpty()) SelectedTagChips(picked, actions.onRemove)
        LazyColumn(modifier = Modifier.weight(1f, fill = false)) {
            if (sections.isEmpty()) {
                item {
                    Text(
                        text = emptyLabel,
                        modifier = Modifier.padding(vertical = MaterialTheme.padding.medium),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            sections.forEach { section ->
                item(key = "section_" + section.category) {
                    Text(
                        text = section.category,
                        modifier = Modifier.padding(top = SectionTopPadding),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
                items(section.tags, key = { "tag_" + it.id }) { tag ->
                    PickerRow(tag, tag.id in state.selected) { actions.onToggle(tag.id) }
                }
            }
        }
    }
}

@Composable
private fun CategoryChips(categories: List<String>, selected: String?, onCategory: (String?) -> Unit) {
    if (categories.isEmpty()) return
    Row(
        modifier = Modifier.horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(PickerSpacing),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onCategory(null) },
            label = { Text(text = stringResource(R.string.tag_picker_all)) },
        )
        categories.forEach { category ->
            FilterChip(
                selected = selected == category,
                onClick = { onCategory(if (selected == category) null else category) },
                modifier = Modifier.testTag(TestTags.TAG_PICKER_CATEGORY_PREFIX + category),
                label = { Text(text = category) },
            )
        }
    }
}

@Composable
fun SelectedTagChips(
    picked: List<Tag>,
    onRemove: (Long) -> Unit,
    modifier: Modifier = Modifier,
    chipTestTagPrefix: String = TestTags.TAG_PICKER_PINNED_PREFIX,
    trailing: @Composable () -> Unit = {},
) {
    FlowRow(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(PickerSpacing)) {
        picked.forEach { tag ->
            InputChip(
                selected = true,
                onClick = { onRemove(tag.id) },
                modifier = Modifier.testTag(chipTestTagPrefix + tag.id),
                label = { Text(text = tag.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = { TagChipIcon(tag) },
                trailingIcon = {
                    Icon(
                        AkonIcons.Close,
                        contentDescription = stringResource(R.string.tag_picker_remove, tag.name),
                        modifier = Modifier.size(ChipIconSize),
                    )
                },
            )
        }
        trailing()
    }
}

@Composable
private fun PickerRow(tag: Tag, selected: Boolean, onToggle: () -> Unit) {
    val color = tag.color()
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .heightIn(min = PickerRowHeight)
            .toggleable(value = selected, role = Role.Checkbox, onValueChange = { onToggle() })
            .testTag(TestTags.TAG_PICKER_ROW_PREFIX + tag.id),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        TagAvatar(
            color = color,
            icon = tag.glyph(),
            size = PickerAvatarSize,
            iconSize = PickerGlyphSize,
            tint = pillTextColor(color).color(),
        )
        Text(
            text = tag.name,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        CheckCircle(selected)
    }
}

@Composable
private fun CheckCircle(selected: Boolean) {
    val colors = MaterialTheme.colorScheme
    if (selected) {
        Box(
            modifier = Modifier.size(CheckSize).background(colors.primary, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                AkonIcons.Check,
                contentDescription = null,
                modifier = Modifier.size(CheckGlyphSize),
                tint = colors.onPrimary,
            )
        }
    } else {
        Box(modifier = Modifier.size(CheckSize).border(CheckBorder, colors.outline, CircleShape))
    }
}
