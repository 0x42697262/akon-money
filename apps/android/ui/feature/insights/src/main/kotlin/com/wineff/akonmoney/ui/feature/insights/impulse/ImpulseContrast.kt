package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance

private const val CONTRAST_OFFSET = 0.05f

internal fun contrastRatio(first: Color, second: Color): Float {
    val one = first.luminance() + CONTRAST_OFFSET
    val two = second.luminance() + CONTRAST_OFFSET
    return maxOf(one, two) / minOf(one, two)
}

internal fun readableOn(background: Color, candidates: List<Color>): Color =
    candidates.maxBy { contrastRatio(it, background) }
