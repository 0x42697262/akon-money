package com.wineff.akonmoney.ui.feature.scan.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.icons.ScanIcons
import com.wineff.akonmoney.ui.core.navigation.ScanSource
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.feature.scan.R

private val GlyphSize = 72.dp

@Composable
fun CaptureFailedContent(
    source: ScanSource,
    code: ErrorCode?,
    onRetry: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val gallery = source == ScanSource.Gallery
    Surface(modifier = modifier.fillMaxSize().testTag(TestTags.SCAN_CAPTURE_FAILED)) {
        Column(
            modifier = Modifier.fillMaxSize().verticalScroll(
                rememberScrollState(),
            ).padding(MaterialTheme.padding.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium, Alignment.CenterVertically),
        ) {
            Icon(
                ScanIcons.SearchOff,
                contentDescription = null,
                modifier = Modifier.size(GlyphSize),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text =
                stringResource(if (gallery) R.string.capture_failed_open_title else R.string.capture_failed_take_title),
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Text(
                text = code?.let { errorMessage(it) } ?: stringResource(R.string.capture_failed_take_text),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            Button(onClick = onRetry, modifier = Modifier.fillMaxWidth().testTag(TestTags.SCAN_ERROR_RETRY)) {
                Text(text = stringResource(if (gallery) R.string.error_choose_another else R.string.error_retake))
            }
            OutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(text = stringResource(R.string.scan_close))
            }
        }
    }
}
