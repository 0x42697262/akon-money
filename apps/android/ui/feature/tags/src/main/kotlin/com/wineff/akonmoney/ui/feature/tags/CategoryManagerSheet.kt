package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.AdaptiveSheet
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.core.R as CoreR

private val RowVerticalPadding = 4.dp
private val SheetBottomPadding = 16.dp

@Composable
internal fun CategoryManagerSheet(categories: List<CategoryInfo>, actions: TagsActions) {
    AdaptiveSheet(onDismissRequest = actions.onDismiss) {
        CategoryManagerContent(categories, actions)
    }
}

@Composable
fun CategoryManagerContent(categories: List<CategoryInfo>, actions: TagsActions, modifier: Modifier = Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.CATEGORY_MANAGER)
            .verticalScroll(rememberScrollState())
            .padding(bottom = SheetBottomPadding),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.category_manager_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
            )
            TextButton(onClick = actions.onAddCategory, modifier = Modifier.testTag(TestTags.CATEGORY_ADD)) {
                Icon(AkonIcons.CreateNewFolder, contentDescription = null)
                Text(
                    text = stringResource(R.string.category_add),
                    modifier = Modifier.padding(start = MaterialTheme.padding.small),
                )
            }
        }
        Text(
            text = stringResource(R.string.category_manager_summary),
            modifier = Modifier.padding(
                horizontal = MaterialTheme.padding.medium,
                vertical = MaterialTheme.padding.small,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        HorizontalDivider()
        categories.forEach { category -> CategoryRow(category, actions) }
        Row(
            modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
            horizontalArrangement = Arrangement.End,
        ) {
            Button(onClick = actions.onDismiss) { Text(text = stringResource(R.string.category_done)) }
        }
    }
}

@Composable
private fun CategoryRow(category: CategoryInfo, actions: TagsActions) {
    Row(
        modifier =
        Modifier
            .fillMaxWidth()
            .testTag(TestTags.CATEGORY_ROW_PREFIX + category.name)
            .padding(start = MaterialTheme.padding.medium, top = RowVerticalPadding, bottom = RowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(text = category.name, style = MaterialTheme.typography.bodyLarge)
            Text(
                text = pluralStringResource(R.plurals.category_tag_count, category.tagCount, category.tagCount),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        IconButton(
            onClick = { actions.onRenameCategory(category.name) },
            modifier = Modifier.testTag(TestTags.CATEGORY_RENAME_PREFIX + category.name),
        ) {
            Icon(AkonIcons.Edit, contentDescription = stringResource(R.string.category_rename))
        }
        val deletable = category.name != TagsConstants.DEFAULT_CATEGORY || category.tagCount == 0
        IconButton(
            onClick = { actions.onAskDeleteCategory(category.name) },
            enabled = deletable,
            modifier = Modifier.testTag(TestTags.CATEGORY_DELETE_PREFIX + category.name),
        ) {
            Icon(
                imageVector = AkonIcons.Delete,
                contentDescription = stringResource(R.string.category_delete),
                tint = if (deletable) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outlineVariant,
            )
        }
    }
}

@Composable
internal fun CategoryNameDialog(dialog: TagsDialog.CategoryName, actions: TagsActions) {
    val message =
        when (val error = dialog.error) {
            CategoryNameError.Required -> stringResource(R.string.category_error_required)
            CategoryNameError.Duplicate -> stringResource(R.string.category_error_duplicate)
            is CategoryNameError.Store -> error.message.replaceFirstChar { it.titlecase(currentLocale()) }
            null -> null
        }
    val original = dialog.original
    AlertDialog(
        onDismissRequest = actions.onBackToCategories,
        title = {
            Text(
                text =
                if (original == null) {
                    stringResource(R.string.category_name_add_title)
                } else {
                    stringResource(R.string.category_name_rename_title, original)
                },
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
                if (original != null) Text(text = stringResource(R.string.category_name_rename_message))
                OutlinedTextField(
                    value = dialog.text,
                    onValueChange = actions.onCategoryNameChange,
                    modifier = Modifier.fillMaxWidth().testTag(TestTags.CATEGORY_NAME_INPUT),
                    label = { Text(text = stringResource(R.string.category_name_label)) },
                    isError = message != null,
                    supportingText = message?.let { { Text(text = it) } },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = actions.onSaveCategoryName,
                modifier = Modifier.testTag(TestTags.CATEGORY_NAME_CONFIRM),
            ) {
                Text(text = stringResource(R.string.category_name_save))
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onBackToCategories) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}

@Composable
internal fun DeleteCategoryDialog(dialog: TagsDialog.ConfirmDeleteCategory, actions: TagsActions) {
    AlertDialog(
        onDismissRequest = actions.onBackToCategories,
        title = { Text(text = stringResource(R.string.category_delete_title, dialog.category)) },
        text = {
            Text(
                text =
                if (dialog.tagCount == 0) {
                    stringResource(R.string.category_delete_empty)
                } else {
                    pluralStringResource(
                        R.plurals.category_delete_message,
                        dialog.tagCount,
                        dialog.tagCount,
                        TagsConstants.DEFAULT_CATEGORY,
                    )
                },
            )
        },
        confirmButton = {
            TextButton(
                onClick = actions.onConfirmDeleteCategory,
                modifier = Modifier.testTag(TestTags.CATEGORY_DELETE_CONFIRM),
            ) {
                Text(text = stringResource(CoreR.string.action_delete), color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = actions.onBackToCategories) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
