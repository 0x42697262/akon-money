package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.core.theme.ThemePreset
import com.wineff.akonmoney.ui.feature.insights.impulse.contrastRatio
import org.junit.Rule
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.Test
import kotlin.test.assertTrue

private const val AA_TEXT = 4.5f
private const val NON_TEXT = 3f

private class Palette(val texts: Map<String, Color>, val surfaces: Map<String, Color>)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ScenariosContrastTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the savings, warning and hint texts reach 4_5 to 1 on every surface they sit on, in every theme`() {
        val palettes = mutableMapOf<String, Palette>()
        compose.setContent {
            ThemePreset.entries.forEach { preset ->
                listOf(ThemeMode.Dark, ThemeMode.Light).forEach { mode ->
                    listOf(false, true).forEach { pureBlack ->
                        AkonTheme(themeMode = mode, preset = preset, pureBlack = pureBlack) {
                            val scheme = MaterialTheme.colorScheme
                            palettes["$preset $mode black=$pureBlack"] =
                                Palette(
                                    texts = mapOf("good" to scenarioGood(), "warn" to scenarioWarn()),
                                    surfaces =
                                    mapOf(
                                        "background" to scheme.background,
                                        "container" to scheme.surfaceContainer,
                                        "low" to scheme.surfaceContainerLow,
                                        "high" to scheme.surfaceContainerHigh,
                                        "highest" to scheme.surfaceContainerHighest,
                                    ),
                                )
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(palettes.size >= ThemePreset.entries.size * 2)
        val failures =
            palettes.flatMap { (name, palette) ->
                palette.texts.flatMap { (text, color) ->
                    palette.surfaces.mapNotNull { (surface, back) ->
                        val ratio = contrastRatio(color, back)
                        "$name $text on $surface: $ratio".takeIf { ratio < AA_TEXT }
                    }
                }
            }
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }

    @Test
    fun `the bar tracks reach 3 to 1 on their card in every theme`() {
        val failures = mutableListOf<String>()
        compose.setContent {
            ThemePreset.entries.forEach { preset ->
                listOf(ThemeMode.Dark, ThemeMode.Light).forEach { mode ->
                    listOf(false, true).forEach { pureBlack ->
                        AkonTheme(themeMode = mode, preset = preset, pureBlack = pureBlack) {
                            val ratio = contrastRatio(scenarioTrack(), MaterialTheme.colorScheme.surfaceContainer)
                            if (ratio < NON_TEXT) failures += "$preset $mode black=$pureBlack: $ratio"
                        }
                    }
                }
            }
        }
        compose.waitForIdle()
        assertTrue(failures.isEmpty(), failures.joinToString("\n"))
    }
}
