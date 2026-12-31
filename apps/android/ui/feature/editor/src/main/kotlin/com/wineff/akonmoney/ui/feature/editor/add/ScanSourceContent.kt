package com.wineff.akonmoney.ui.feature.editor.add

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.components.addbutton.SheetHandle
import com.wineff.akonmoney.ui.core.components.addbutton.SourceRow
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.editor.R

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
