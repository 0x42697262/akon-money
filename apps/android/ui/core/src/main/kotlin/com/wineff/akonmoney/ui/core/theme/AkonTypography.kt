// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

internal val AkonTypography = Typography()

val Typography.header: TextStyle
    @Composable
    get() =
        bodyMedium.copy(
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )

val Typography.amount: TextStyle
    @Composable
    get() = bodyMedium.copy(fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Medium)

val Typography.amountSmall: TextStyle
    @Composable
    get() = bodySmall.copy(fontFamily = FontFamily.Monospace)

val Typography.amountLarge: TextStyle
    @Composable
    get() = displaySmall.copy(fontFamily = FontFamily.Monospace)
