package com.wineff.akonmoney.ui.feature.insights.impulse

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val MID_GRAY = 0xFF959595
private const val DARK_CELL = 0xFF202020
private const val LIGHT_CELL = 0xFFB4C5FF
private const val AA_TEXT = 4.5f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ImpulseContrastTest {
    @get:Rule
    val compose = createComposeRule()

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

    @Test
    fun `every heat step of every theme reaches 4_5 to 1 for its number`() {
        val schemes = mutableMapOf<String, ColorScheme>()
        compose.setContent {
            ThemePreset.entries.forEach { preset ->
                listOf(ThemeMode.Dark, ThemeMode.Light).forEach { mode ->
                    listOf(false, true).forEach { pureBlack ->
                        AkonTheme(themeMode = mode, preset = preset, pureBlack = pureBlack) {
                            schemes["$preset $mode black=$pureBlack"] = MaterialTheme.colorScheme
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(schemes.size >= ThemePreset.entries.size * 2)
        val failures =
            schemes.flatMap { (name, scheme) ->
                val shades =
                    heatShades(
                        scheme.primary,
                        scheme.surfaceContainerHighest,
                        listOf(scheme.onSurface, scheme.inverseOnSurface),
                        ImpulseConstants.HEAT_STEPS,
                    )
                assertEquals(ImpulseConstants.HEAT_STEPS, shades.map { it.fill }.distinct().size, name)
                shades.mapIndexedNotNull { step, shade ->
                    val ratio = contrastRatio(shade.text, shade.fill)
                    "$name step ${step + 1}: $ratio".takeIf { ratio < AA_TEXT }
                }
            }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `heat steps grow stronger from the first to the last`() {
        val shades = heatShades(Color(LIGHT_CELL), Color(DARK_CELL), listOf(light, dark), ImpulseConstants.HEAT_STEPS)
        val distances = shades.map { contrastRatio(it.fill, Color(DARK_CELL)) }
        assertEquals(distances.sorted(), distances)
        assertEquals(distances.size, distances.distinct().size)
    }
}
