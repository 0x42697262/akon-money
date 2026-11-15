// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings.widget

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.util.secondaryItemAlpha

private const val SUBTITLE_MAX_LINES = 10

@Composable
fun TextPreferenceWidget(
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    widget: @Composable (() -> Unit)? = null,
    enabled: Boolean = true,
    onPreferenceClick: (() -> Unit)? = null,
) {
    BasePreferenceWidget(
        modifier = modifier,
        title = title,
        subcomponent =
        if (!subtitle.isNullOrBlank()) {
            {
                Text(
                    text = subtitle,
                    modifier = Modifier.padding(horizontal = PrefsHorizontalPadding).secondaryItemAlpha(),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = SUBTITLE_MAX_LINES,
                )
            }
        } else {
            null
        },
        icon =
        if (icon != null) {
            { Icon(imageVector = icon, tint = iconTint, contentDescription = null) }
        } else {
            null
        },
        onClick = onPreferenceClick,
        widget = widget,
        enabled = enabled,
    )
}

@Composable
fun ChevronWidget() {
    Icon(
        imageVector = AkonIcons.ChevronRight,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@PreviewLightDark
@Composable
private fun TextPreferenceWidgetPreview() {
    AkonTheme {
        Surface {
            Column {
                TextPreferenceWidget(
                    title = stringResource(R.string.sample_pref_appearance),
                    subtitle = stringResource(R.string.sample_pref_appearance_summary),
                    icon = AkonIcons.Palette,
                    onPreferenceClick = {},
                )
                TextPreferenceWidget(
                    title = stringResource(R.string.sample_pref_week_start),
                    subtitle = stringResource(R.string.sample_pref_week_start_value),
                    widget = { ChevronWidget() },
                    onPreferenceClick = {},
                )
            }
        }
    }
}
