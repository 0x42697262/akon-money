package com.wineff.akonmoney.ui.feature.scan.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R
import com.wineff.akonmoney.ui.core.R as CoreR

@Stable
class NewTagActions(
    val onName: (String) -> Unit = {},
    val onCategory: (String) -> Unit = {},
    val onCreate: () -> Unit = {},
    val onCancel: () -> Unit = {},
)

@Composable
fun NewTagContent(sheet: ReviewDialog.NewTag, categories: List<String>, actions: NewTagActions) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(MaterialTheme.padding.medium),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        Text(text = stringResource(R.string.review_new_tag_title), style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(
            value = sheet.name,
            onValueChange = actions.onName,
            label = { Text(text = stringResource(R.string.review_new_tag_name)) },
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_REVIEW_NEW_TAG_NAME),
        )
        Text(
            text = stringResource(R.string.review_new_tag_category),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small)) {
            categories.forEach { category ->
                FilterChip(
                    selected = category == sheet.category,
                    onClick = { actions.onCategory(category) },
                    label = { Text(text = category) },
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = actions.onCancel) { Text(text = stringResource(CoreR.string.action_cancel)) }
            Button(
                onClick = actions.onCreate,
                enabled = sheet.name.isNotBlank(),
                modifier = Modifier.testTag(TestTags.SCAN_REVIEW_NEW_TAG_CREATE),
            ) { Text(text = stringResource(R.string.review_new_tag_create)) }
        }
    }
}
