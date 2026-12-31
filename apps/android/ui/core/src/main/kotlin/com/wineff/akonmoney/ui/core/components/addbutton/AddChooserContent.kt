package com.wineff.akonmoney.ui.core.components.addbutton

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.theme.padding

private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val HandleShape = RoundedCornerShape(2.dp)
private val SourceIconSize = 48.dp
private val SourceShape = RoundedCornerShape(16.dp)

@Composable
fun AddChooserContent(onScan: () -> Unit, onAddExpense: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .testTag(TestTags.ADD_CHOOSER)
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = MaterialTheme.padding.large),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        SheetHandle(Modifier.align(Alignment.CenterHorizontally))
        Text(text = stringResource(R.string.add_chooser_title), style = MaterialTheme.typography.headlineSmall)
        SourceRow(
            icon = ScanIcons.DocumentScanner,
            title = stringResource(R.string.add_chooser_scan),
            subtitle = stringResource(R.string.add_chooser_scan_hint),
            modifier = Modifier.testTag(TestTags.ADD_SCAN),
            onClick = onScan,
        )
        SourceRow(
            icon = AkonIcons.Edit,
            title = stringResource(R.string.add_chooser_expense),
            subtitle = stringResource(R.string.add_chooser_expense_hint),
            modifier = Modifier.testTag(TestTags.ADD_CHOOSER_EXPENSE),
            onClick = onAddExpense,
        )
    }
}

@Composable
fun SourceRow(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        shape = SourceShape,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
        modifier = modifier.fillMaxWidth().clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(MaterialTheme.padding.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
        ) {
            Box(
                modifier =
                Modifier.size(SourceIconSize).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSecondaryContainer)
            }
            Column {
                Text(text = title, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun SheetHandle(modifier: Modifier = Modifier) {
    Box(
        modifier =
        modifier
            .padding(vertical = MaterialTheme.padding.small)
            .size(HandleWidth, HandleHeight)
            .background(MaterialTheme.colorScheme.onSurfaceVariant, HandleShape),
    )
}
