// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.paddingFromBaseline
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.secondaryItemAlpha

private val EmptyIconSize = 64.dp
private val EmptyTitleBaseline = 32.dp
private val EmptyMessageBaseline = 24.dp

data class EmptyScreenAction(
    val title: String,
    val icon: ImageVector?,
    val primary: Boolean = false,
    val testTag: String? = null,
    val onClick: () -> Unit,
)

@Composable
fun EmptyScreen(
    title: String,
    modifier: Modifier = Modifier,
    message: String? = null,
    icon: ImageVector? = null,
    actions: List<EmptyScreenAction> = emptyList(),
) {
    Column(
        modifier =
        modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MaterialTheme.padding.large),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(EmptyIconSize).secondaryItemAlpha(),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = title,
            modifier = Modifier.paddingFromBaseline(top = EmptyTitleBaseline),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        if (message != null) {
            Text(
                text = message,
                modifier = Modifier.paddingFromBaseline(top = EmptyMessageBaseline).secondaryItemAlpha(),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
            )
        }
        if (actions.isNotEmpty()) {
            Column(
                modifier = Modifier.padding(top = MaterialTheme.padding.large),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(MaterialTheme.padding.small),
            ) {
                actions.forEach { EmptyScreenButton(it) }
            }
        }
    }
}

@Composable
private fun EmptyScreenButton(action: EmptyScreenAction) {
    val content: @Composable () -> Unit = {
        if (action.icon != null) {
            Icon(
                imageVector = action.icon,
                contentDescription = null,
                modifier = Modifier.size(ButtonDefaults.IconSize),
            )
            Text(text = action.title, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
        } else {
            Text(text = action.title)
        }
    }
    val modifier = action.testTag?.let { Modifier.testTag(it) } ?: Modifier
    if (action.primary) {
        FilledTonalButton(onClick = action.onClick, modifier = modifier) { content() }
    } else {
        TextButton(onClick = action.onClick, modifier = modifier) { content() }
    }
}

@PreviewLightDark
@Composable
private fun EmptyScreenPreview() {
    AkonTheme {
        EmptyScreen(
            title = stringResource(R.string.sample_empty_title),
            message = stringResource(R.string.sample_empty_message),
            icon = AkonIcons.Savings,
            actions =
            listOf(
                EmptyScreenAction(stringResource(R.string.sample_empty_restore), null, primary = true) {},
                EmptyScreenAction(stringResource(R.string.sample_empty_add), AkonIcons.Add) {},
            ),
        )
    }
}
