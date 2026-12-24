package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MID_GRAY = 0xFF959595
private const val DARK_CELL = 0xFF202020
private const val LIGHT_CELL = 0xFFB4C5FF
private const val AA_TEXT = 4.5f

class ImpulseContrastTest {
    private val light = Color.White
    private val dark = Color.Black

    @Test
    fun `the contrast ratio is the WCAG one`() {
        assertEquals(21f, contrastRatio(light, dark), 0.01f)
        assertEquals(1f, contrastRatio(dark, dark), 0.001f)
        assertEquals(contrastRatio(light, Color(MID_GRAY)), contrastRatio(Color(MID_GRAY), light), 0.001f)
    }

    @Test
    fun `a heat number takes the color with the higher contrast ratio, not the larger luminance gap`() {
        assertEquals(dark, readableOn(Color(MID_GRAY), listOf(light, dark)))
        assertEquals(light, readableOn(Color(DARK_CELL), listOf(light, dark)))
        assertEquals(dark, readableOn(Color(LIGHT_CELL), listOf(light, dark)))
        assertTrue(contrastRatio(readableOn(Color(MID_GRAY), listOf(light, dark)), Color(MID_GRAY)) >= AA_TEXT)
    }
}
