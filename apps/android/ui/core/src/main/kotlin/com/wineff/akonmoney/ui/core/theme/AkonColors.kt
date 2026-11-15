package com.wineff.akonmoney.ui.core.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

@Immutable
data class AkonColors(val good: Color, val warn: Color, val avatarContent: Color)

internal val DarkAkonColors =
    AkonColors(
        good = Color(0xFF8BD6A0),
        warn = Color(0xFFF2C26B),
        avatarContent = Color(0xFF111111),
    )

internal val LightAkonColors =
    AkonColors(
        good = Color(0xFF1E6B3A),
        warn = Color(0xFF8A5A00),
        avatarContent = Color(0xFF111111),
    )

val LocalAkonColors = staticCompositionLocalOf { DarkAkonColors }

val MaterialTheme.akonColors: AkonColors
    @Composable
    @ReadOnlyComposable
    get() = LocalAkonColors.current
