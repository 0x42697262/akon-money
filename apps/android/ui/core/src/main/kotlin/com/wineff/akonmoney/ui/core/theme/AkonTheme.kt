// Adapted from https://github.com/mihonapp/mihon
// Copyright 2015 Javier Tomás, 2024 Mihon Open Source Project, Apache-2.0
package com.wineff.akonmoney.ui.core.theme

import android.content.Context
import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.wineff.akonmoney.ui.core.theme.colorscheme.BaseColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.CatppuccinColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.DefaultColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.DynamicColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.GreenAppleColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.LavenderColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.MidnightDuskColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.MonochromeColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.NordColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.StrawberryColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.TakoColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.TealTurquoiseColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.TidalWaveColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.TokyoNightColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.YinYangColorScheme
import com.wineff.akonmoney.ui.core.theme.colorscheme.YotsubaColorScheme

@ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
val isDynamicColorAvailable: Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S

@Composable
fun AkonTheme(
    themeMode: ThemeMode = ThemeMode.System,
    preset: ThemePreset = ThemePreset.Default,
    pureBlack: Boolean = false,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val isDark =
        when (themeMode) {
            ThemeMode.System -> isSystemInDarkTheme()
            ThemeMode.Light -> false
            ThemeMode.Dark -> true
        }
    val colorScheme =
        remember(preset, isDark, pureBlack, dynamicColor) {
            themeColorScheme(context, preset, isDark, pureBlack, dynamicColor)
        }
    CompositionLocalProvider(LocalAkonColors provides if (isDark) DarkAkonColors else LightAkonColors) {
        MaterialTheme(colorScheme = colorScheme, typography = AkonTypography, content = content)
    }
}

private fun themeColorScheme(
    context: Context,
    preset: ThemePreset,
    isDark: Boolean,
    isPureBlack: Boolean,
    dynamicColor: Boolean,
): ColorScheme {
    val useDynamic = dynamicColor && isDynamicColorAvailable
    val scheme =
        if (useDynamic) {
            DynamicColorScheme(context)
        } else {
            colorSchemes.getValue(preset)
        }
    return scheme.getColorScheme(
        isDark = isDark,
        isPureBlack = isPureBlack,
        overrideDarkSurfaceContainers = !useDynamic,
    )
}

private val colorSchemes: Map<ThemePreset, BaseColorScheme> =
    mapOf(
        ThemePreset.Default to DefaultColorScheme,
        ThemePreset.Catppuccin to CatppuccinColorScheme,
        ThemePreset.GreenApple to GreenAppleColorScheme,
        ThemePreset.Lavender to LavenderColorScheme,
        ThemePreset.MidnightDusk to MidnightDuskColorScheme,
        ThemePreset.Nord to NordColorScheme,
        ThemePreset.Strawberry to StrawberryColorScheme,
        ThemePreset.Tako to TakoColorScheme,
        ThemePreset.TealTurquoise to TealTurquoiseColorScheme,
        ThemePreset.TidalWave to TidalWaveColorScheme,
        ThemePreset.TokyoNight to TokyoNightColorScheme,
        ThemePreset.YinYang to YinYangColorScheme,
        ThemePreset.Yotsuba to YotsubaColorScheme,
        ThemePreset.Monochrome to MonochromeColorScheme,
    )
