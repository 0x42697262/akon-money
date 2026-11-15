// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings.widget

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import com.wineff.akonmoney.ui.core.R
import com.wineff.akonmoney.ui.core.theme.AkonTheme

@Composable
fun SwitchPreferenceWidget(
    title: String,
    onCheckedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    icon: ImageVector? = null,
    checked: Boolean = false,
    enabled: Boolean = true,
) {
    TextPreferenceWidget(
        modifier = modifier,
        title = title,
        subtitle = subtitle,
        icon = icon,
        widget = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                modifier = Modifier.padding(start = TrailingWidgetBuffer),
            )
        },
        enabled = enabled,
        onPreferenceClick = { onCheckedChanged(!checked) },
    )
}

@PreviewLightDark
@Composable
private fun SwitchPreferenceWidgetPreview() {
    AkonTheme {
        Surface {
            Column {
                SwitchPreferenceWidget(
                    title = stringResource(R.string.sample_pref_show_ids),
                    subtitle = stringResource(R.string.sample_pref_show_ids_summary),
                    checked = false,
                    onCheckedChanged = {},
                )
                SwitchPreferenceWidget(
                    title = stringResource(R.string.sample_pref_return),
                    subtitle = stringResource(R.string.sample_pref_return_summary),
                    checked = true,
                    onCheckedChanged = {},
                )
            }
        }
    }
}
