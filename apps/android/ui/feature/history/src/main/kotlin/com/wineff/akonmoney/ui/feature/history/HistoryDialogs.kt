package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.color
import com.wineff.akonmoney.ui.core.R as CoreR

private val GroupSpacing = 8.dp
private val DotSize = 8.dp

@Composable
internal fun TagPickDialog(title: String, groups: List<TagGroup>, onPick: (Long) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(text = title) },
        text = {
            if (groups.all { it.tags.isEmpty() }) {
                Text(text = stringResource(R.string.history_pick_none))
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(GroupSpacing)) {
                    items(groups, key = { it.category }) { group ->
                        Column {
                            if (group.category.isNotEmpty()) {
                                Text(
                                    text = group.category,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(GroupSpacing)) {
                                group.tags.forEach { tag ->
                                    AssistChip(
                                        onClick = { onPick(tag.id) },
                                        label = { Text(text = tag.name) },
                                        modifier = Modifier.testTag(TestTags.HISTORY_PICK_TAG_PREFIX + tag.id),
                                        leadingIcon = {
                                            Box(Modifier.size(DotSize).background(tag.color(), CircleShape))
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(text = stringResource(CoreR.string.action_cancel)) }
        },
    )
}
