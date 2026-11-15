// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.settings.widget

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.wineff.akonmoney.ui.core.icons.AkonIcons
import com.wineff.akonmoney.ui.core.theme.padding
import com.wineff.akonmoney.ui.core.util.secondaryItemAlpha

private val InfoIconSize = 18.dp

@Composable
internal fun InfoWidget(text: String) {
    Row(
        modifier =
        Modifier
            .padding(horizontal = PrefsHorizontalPadding, vertical = MaterialTheme.padding.small)
            .secondaryItemAlpha(),
        horizontalArrangement = Arrangement.spacedBy(MaterialTheme.padding.medium),
    ) {
        Icon(
            imageVector = AkonIcons.Info,
            contentDescription = null,
            modifier = Modifier.size(InfoIconSize),
        )
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
        )
    }
}
