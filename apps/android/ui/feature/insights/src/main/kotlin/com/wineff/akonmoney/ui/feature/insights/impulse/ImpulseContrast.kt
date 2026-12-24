package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance

private const val CONTRAST_OFFSET = 0.05f
private const val MIN_TEXT_CONTRAST = 4.5f
private const val MIN_HEAT_PERCENT = 12
private const val FULL_PERCENT = 100
private const val PERCENT = 100f

internal fun contrastRatio(first: Color, second: Color): Float {
    val one = first.luminance() + CONTRAST_OFFSET
    val two = second.luminance() + CONTRAST_OFFSET
    return maxOf(one, two) / minOf(one, two)
}

internal fun readableOn(background: Color, candidates: List<Color>): Color =
    candidates.maxBy { contrastRatio(it, background) }

internal data class HeatShade(val fill: Color, val text: Color)

internal fun heatShades(primary: Color, track: Color, texts: List<Color>, steps: Int): List<HeatShade> {
    val fills = (MIN_HEAT_PERCENT..FULL_PERCENT).map { primary.copy(alpha = it / PERCENT).compositeOver(track) }
    val themed = readableShades(fills, texts)
    val pool = themed.takeIf { it.size >= steps } ?: readableShades(fills, texts + listOf(Color.Black, Color.White))
    val last = pool.lastIndex
    return (0 until steps).mapNotNull { step ->
        pool.getOrNull(if (steps <= 1) last else step * last / (steps - 1))
    }
}

private fun readableShades(fills: List<Color>, texts: List<Color>): List<HeatShade> = fills
    .map { fill -> HeatShade(fill, readableOn(fill, texts)) }
    .filter { contrastRatio(it.text, it.fill) >= MIN_TEXT_CONTRAST }
