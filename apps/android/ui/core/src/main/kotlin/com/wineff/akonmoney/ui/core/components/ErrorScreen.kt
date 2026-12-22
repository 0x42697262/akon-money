package com.wineff.akonmoney.ui.core.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.AkonTheme

@Composable
fun ErrorScreen(onRetry: () -> Unit, modifier: Modifier = Modifier) {
    EmptyScreen(
        title = stringResource(R.string.error_load_title),
        modifier = modifier.testTag(TestTags.ERROR_SCREEN),
        message = stringResource(R.string.error_load_message),
        icon = AkonIcons.Error,
        actions =
        listOf(
            EmptyScreenAction(
                title = stringResource(R.string.action_retry),
                icon = AkonIcons.Replay,
                primary = true,
                testTag = TestTags.ERROR_RETRY,
                onClick = onRetry,
            ),
        ),
    )
}

@PreviewLightDark
@Composable
private fun ErrorScreenPreview() {
    AkonTheme {
        ErrorScreen(onRetry = {})
    }
}
