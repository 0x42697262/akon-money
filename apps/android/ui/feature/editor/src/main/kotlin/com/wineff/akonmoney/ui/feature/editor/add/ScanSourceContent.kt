package com.wineff.akonmoney.ui.feature.editor.add

import androidx.activity.compose.BackHandler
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
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.editor.R

private val HandleWidth = 32.dp
private val HandleHeight = 4.dp
private val HandleShape = RoundedCornerShape(2.dp)
private val SourceIconSize = 48.dp
private val SourceShape = RoundedCornerShape(16.dp)

@Composable
fun ScanSourceContent(onSource: (ScanSource) -> Unit, onBack: () -> Unit, modifier: Modifier = Modifier) {
    BackHandler(onBack = onBack)
    Column(
        modifier =
        modifier
            .fillMaxWidth()
            .padding(horizontal = MaterialTheme.padding.medium)
            .padding(bottom = MaterialTheme.padding.large),
        verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
    ) {
        SheetHandle(Modifier.align(Alignment.CenterHorizontally))
        Text(text = stringResource(R.string.scan_source_title), style = MaterialTheme.typography.headlineSmall)
        Text(
            text = stringResource(R.string.scan_source_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SourceRow(
            icon = ScanIcons.PhotoCamera,
            title = stringResource(R.string.scan_source_camera),
            subtitle = stringResource(R.string.scan_source_camera_hint),
            modifier = Modifier.testTag(TestTags.SCAN_SOURCE_CAMERA),
            onClick = { onSource(ScanSource.Camera) },
        )
        SourceRow(
            icon = ScanIcons.PhotoLibrary,
            title = stringResource(R.string.scan_source_gallery),
            subtitle = stringResource(R.string.scan_source_gallery_hint),
            modifier = Modifier.testTag(TestTags.SCAN_SOURCE_GALLERY),
            onClick = { onSource(ScanSource.Gallery) },
        )
    }
}

@Composable
internal fun SourceRow(icon: ImageVector, title: String, subtitle: String, modifier: Modifier, onClick: () -> Unit) {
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
internal fun SheetHandle(modifier: Modifier = Modifier) {
    Box(
        modifier =
        modifier
            .padding(vertical = MaterialTheme.padding.small)
            .size(HandleWidth, HandleHeight)
            .background(MaterialTheme.colorScheme.onSurfaceVariant, HandleShape),
    )
}
