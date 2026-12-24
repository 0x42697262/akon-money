package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import com.wineff.akonmoney.ui.core.theme.akonColors
import com.wineff.akonmoney.ui.feature.insights.impulse.contrastRatio

private const val AA_TEXT = 4.5f
private const val NON_TEXT = 3f
private const val BLEND_STEPS = 20
private const val DARK_SURFACE = 0.5f

private fun ColorScheme.textSurfaces(): List<Color> =
    listOf(background, surfaceContainerLow, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest)

internal fun readableOnAll(base: Color, surfaces: List<Color>, ratio: Float = AA_TEXT): Color {
    val darkSurfaces = surfaces.first().luminance() < DARK_SURFACE
    val target = if (darkSurfaces) Color.White else Color.Black
    val shades = (0..BLEND_STEPS).map { step -> lerp(base, target, step.toFloat() / BLEND_STEPS) }
    return shades.firstOrNull { shade -> surfaces.all { contrastRatio(shade, it) >= ratio } } ?: target
}

@Composable
internal fun scenarioGood(): Color {
    val scheme = MaterialTheme.colorScheme
    val base = MaterialTheme.akonColors.good
    return remember(scheme, base) { readableOnAll(base, scheme.textSurfaces()) }
}

@Composable
internal fun scenarioWarn(): Color {
    val scheme = MaterialTheme.colorScheme
    val base = MaterialTheme.akonColors.warn
    return remember(scheme, base) { readableOnAll(base, scheme.textSurfaces()) }
}

@Composable
internal fun scenarioTrack(): Color {
    val scheme = MaterialTheme.colorScheme
    return remember(scheme) { readableOnAll(scheme.outlineVariant, listOf(scheme.surfaceContainer), NON_TEXT) }
}
