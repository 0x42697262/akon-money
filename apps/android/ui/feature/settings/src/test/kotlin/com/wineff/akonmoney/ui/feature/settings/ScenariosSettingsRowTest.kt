package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

private fun withScenarios(settings: ScenariosSettings) = SettingsState(
    load = LoadState.Content,
    preferences = Preferences(scenarios = settings),
    mainCurrency = PHP,
    scenarioRules = SETTINGS_SCENARIO_RULES,
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-night-xhdpi")
class ScenariosSettingsRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the reports group sums up scenarios and opens its adjust sheet`() {
        var opened = 0
        composeRule.setContent {
            AkonTheme {
                GeneralContent(
                    withScenarios(ScenariosSettings(650, 20, 20_000_000L, 500_000L, "PHP")),
                    SettingsActions(onScenarios = { opened++ }),
                )
            }
        }

        composeRule.onNodeWithText("6.5% a year, 20 years, goal ₱200,000").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Scenarios").performScrollTo().performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `default scenarios settings read as the defaults, and a goal in another currency is left out`() {
        composeRule.setContent {
            AkonTheme {
                GeneralContent(
                    withScenarios(ScenariosSettings(goalMinor = 5_000L, currency = "USD")),
                    SettingsActions(),
                )
            }
        }

        composeRule.onNodeWithText("Default growth, default length").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun reportsGroup() = captureRoboImage("src/test/screenshots/t120-scenarios-settings-general.png") {
        AkonTheme(themeMode = ThemeMode.Dark) {
            GeneralContent(withScenarios(ScenariosSettings(650, 20, 20_000_000L, 500_000L, "PHP")), SettingsActions())
        }
    }
}
