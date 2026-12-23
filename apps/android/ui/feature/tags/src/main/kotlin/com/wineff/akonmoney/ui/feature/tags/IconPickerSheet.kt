package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.icons.MaterialSymbol
import com.wineff.akonmoney.ui.core.icons.MaterialSymbolTable
import com.wineff.akonmoney.ui.core.icons.SymbolIcon
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import java.text.NumberFormat

private val CellMinSize = 48.dp
private val CellSpacing = 6.dp
private val CellShape = RoundedCornerShape(12.dp)
private val CellIconSize = 24.dp
private val SelectedBorderWidth = 2.dp
private val GridHeight = 300.dp
private val SheetBottomPadding = 16.dp
private val SectionSpacing = 10.dp

@Composable
internal fun IconPickerSheet(dialog: TagsDialog.IconPicker, table: MaterialSymbolTable, actions: TagsActions) {
    AdaptiveSheet(onDismissRequest = actions.onCloseIconPicker) {
        IconPickerContent(form = dialog.form, picker = dialog.picker, table = table, actions = actions)
    }
}

@Composable
fun IconPickerContent(
    form: TagForm,
    picker: IconPickerState,
    table: MaterialSymbolTable,
    actions: TagsActions,
    modifier: Modifier = Modifier,
) {
    val shown =
        remember(table, picker) {
            picker.group?.let { table.group(it, picker.query) } ?: table.search(picker.query)
        }
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.ICON_PICKER)
            .padding(bottom = SheetBottomPadding),
        verticalArrangement = Arrangement.spacedBy(SectionSpacing),
    ) {
        PickerTitle(form, actions)
        OutlinedTextField(
            value = picker.query,
            onValueChange = actions.onIconSearch,
            modifier =
            Modifier
                .fillMaxWidth()
                .padding(horizontal = MaterialTheme.padding.medium)
                .testTag(TestTags.ICON_PICKER_SEARCH),
            placeholder = { Text(text = stringResource(R.string.icon_picker_search)) },
            leadingIcon = { Icon(AkonIcons.Search, contentDescription = null) },
            singleLine = true,
        )
        GroupChips(picker, actions)
        if (shown.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().height(GridHeight),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = stringResource(R.string.icon_picker_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            IconGrid(shown, form.icon, actions, Modifier.weight(1f, fill = false))
        }
        val numbers = NumberFormat.getIntegerInstance(currentLocale())
        Text(
            text = stringResource(R.string.icon_picker_count, numbers.format(shown.size), numbers.format(table.size)),
            modifier = Modifier.padding(horizontal = MaterialTheme.padding.medium).testTag(TestTags.ICON_PICKER_COUNT),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PickerTitle(form: TagForm, actions: TagsActions) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = MaterialTheme.padding.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text =
            if (form.name.isBlank()) {
                stringResource(R.string.icon_picker_title_new)
            } else {
                stringResource(R.string.icon_picker_title, form.name.trim())
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.titleLarge,
        )
        TextButton(
            onClick = actions.onResetIcon,
            modifier = Modifier.padding(end = MaterialTheme.padding.small).testTag(TestTags.ICON_PICKER_RESET),
        ) {
            Text(text = stringResource(R.string.icon_picker_reset))
        }
    }
}

@Composable
private fun GroupChips(picker: IconPickerState, actions: TagsActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        FilterChip(
            selected = picker.group == null,
            onClick = { actions.onIconGroup(null) },
            label = { Text(text = stringResource(R.string.icon_picker_results)) },
            modifier = Modifier.testTag(TestTags.ICON_PICKER_RESULTS),
        )
        IconGroup.entries.forEach { group ->
            FilterChip(
                selected = picker.group == group,
                onClick = { actions.onIconGroup(group) },
                label = { Text(text = stringResource(group.label())) },
                modifier = Modifier.testTag(TestTags.ICON_PICKER_GROUP_PREFIX + group.name.lowercase()),
            )
        }
    }
}

@Composable
private fun IconGrid(shown: List<MaterialSymbol>, selected: String?, actions: TagsActions, modifier: Modifier) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(CellMinSize),
        modifier = modifier.fillMaxWidth().height(GridHeight).padding(horizontal = MaterialTheme.padding.medium),
        horizontalArrangement = Arrangement.spacedBy(CellSpacing),
        verticalArrangement = Arrangement.spacedBy(CellSpacing),
    ) {
        items(shown, key = { it.name }) { symbol ->
            IconCell(symbol, selected == symbol.name) { actions.onPickIcon(symbol.name) }
        }
    }
}

@Composable
private fun IconCell(symbol: MaterialSymbol, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        modifier =
        Modifier
            .height(CellMinSize)
            .background(if (selected) colors.primaryContainer else colors.surfaceContainerHighest, CellShape)
            .then(if (selected) Modifier.border(SelectedBorderWidth, colors.primary, CellShape) else Modifier)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        SymbolIcon(
            symbol = symbol,
            size = CellIconSize,
            tint = if (selected) colors.onPrimaryContainer else colors.onSurface,
            testTag = TestTags.ICON_PICKER_ITEM_PREFIX + symbol.name,
            contentDescription = symbol.label,
        )
    }
}

private fun IconGroup.label(): Int = when (this) {
    IconGroup.Food -> R.string.icon_group_food
    IconGroup.Transport -> R.string.icon_group_transport
    IconGroup.Shopping -> R.string.icon_group_shopping
    IconGroup.Bills -> R.string.icon_group_bills
    IconGroup.Health -> R.string.icon_group_health
    IconGroup.Money -> R.string.icon_group_money
    IconGroup.Home -> R.string.icon_group_home
    IconGroup.Fun -> R.string.icon_group_fun
}
