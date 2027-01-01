package com.wineff.akonmoney.ui.core.components.tagpicker

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons

private val FieldShapeRadius = 14.dp
private val FieldPadding = 12.dp
private val FieldSpacing = 8.dp
private val ChooseMinHeight = 32.dp
private val ChooseIconSize = 18.dp
private val ChooseSpacing = 4.dp

@Composable
fun TagField(
    picked: List<Tag>,
    hidden: List<Tag>,
    mode: TagPickMode,
    onOpen: () -> Unit,
    onRemove: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val empty = picked.isEmpty() && hidden.isEmpty()
    Surface(
        modifier = modifier.fillMaxWidth().testTag(TestTags.TAG_FIELD),
        shape = RoundedCornerShape(FieldShapeRadius),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        onClick = onOpen,
    ) {
        Column(modifier = Modifier.padding(FieldPadding), verticalArrangement = Arrangement.spacedBy(FieldSpacing)) {
            SelectedTagChips(
                picked = picked,
                onRemove = onRemove,
                chipTestTagPrefix = TestTags.TAG_FIELD_CHIP_PREFIX,
                hidden = hidden,
            ) {
                if (empty) {
                    Text(
                        text =
                        stringResource(
                            if (mode ==
                                TagPickMode.Filter
                            ) {
                                R.string.tag_field_all
                            } else {
                                R.string.tag_field_none
                            },
                        ),
                        modifier = Modifier.align(Alignment.CenterVertically),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(
                    modifier =
                    Modifier
                        .heightIn(min = ChooseMinHeight)
                        .align(Alignment.CenterVertically)
                        .clickable(role = Role.Button, onClick = onOpen)
                        .testTag(TestTags.TAG_FIELD_CHOOSE),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(ChooseSpacing),
                ) {
                    Icon(
                        AkonIcons.Add,
                        contentDescription = null,
                        modifier = Modifier.size(ChooseIconSize),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = stringResource(R.string.tag_field_choose),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            if (mode == TagPickMode.Filter && !empty) {
                Text(
                    text = stringResource(R.string.tag_field_legend),
                    modifier = Modifier.testTag(TestTags.TAG_FIELD_LEGEND),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}
