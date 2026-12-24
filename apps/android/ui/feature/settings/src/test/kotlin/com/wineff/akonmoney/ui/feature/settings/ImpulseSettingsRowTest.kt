package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

private const val COFFEE_ID = 50L
private const val SNACKS_ID = 51L

private fun withImpulse(settings: ImpulseSettings) = SettingsState(
    load = LoadState.Content,
    preferences = Preferences(impulse = settings),
    mainCurrency = PHP,
    tagIds = setOf(COFFEE_ID, SNACKS_ID),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-night-xhdpi")
class ImpulseSettingsRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the reports group sums up impulse and opens its adjust sheet`() {
        var opened = 0
        composeRule.setContent {
            AkonTheme {
                GeneralContent(
                    withImpulse(ImpulseSettings(15_000L, "PHP", listOf(COFFEE_ID, SNACKS_ID))),
                    SettingsActions(onImpulse = { opened++ }),
                )
            }
        }

        composeRule.onNodeWithText("₱150 or less, 2 tags").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Impulse").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `default impulse settings read as auto with the default tags`() {
        composeRule.setContent {
            AkonTheme { GeneralContent(withImpulse(ImpulseSettings.DEFAULT), SettingsActions()) }
        }

        composeRule.onNodeWithText("Auto, default tags").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a custom amount saved in another currency reads as auto`() {
        composeRule.setContent {
            AkonTheme {
                GeneralContent(withImpulse(ImpulseSettings(15_000L, "USD", listOf(COFFEE_ID))), SettingsActions())
            }
        }

        composeRule.onNodeWithText("Auto, 1 tag").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun reportsGroup() = captureRoboImage("src/test/screenshots/t110-impulse-settings-general.png") {
        AkonTheme(themeMode = ThemeMode.Dark) {
            GeneralContent(
                withImpulse(ImpulseSettings(15_000L, "PHP", listOf(COFFEE_ID, SNACKS_ID))),
                SettingsActions(),
            )
        }
    }
}
