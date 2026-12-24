package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.MomentumSettings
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

private const val RENT_ID = 36L
private const val BILLS_ID = 37L

private fun withMomentum(settings: MomentumSettings) = SettingsState(
    load = LoadState.Content,
    preferences = Preferences(momentum = settings),
    mainCurrency = PHP,
    tagIds = setOf(RENT_ID, BILLS_ID),
)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-night-xhdpi")
class MomentumSettingsRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the reports group sums up momentum and opens its adjust sheet`() {
        var opened = 0
        composeRule.setContent {
            AkonTheme {
                GeneralContent(
                    withMomentum(MomentumSettings(250_000L, "PHP", listOf(RENT_ID, BILLS_ID))),
                    SettingsActions(onMomentum = { opened++ }),
                )
            }
        }

        composeRule.onNodeWithText("Reports").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("₱2,500 or more, 2 tags left out").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Momentum").performClick()
        assertEquals(1, opened)
    }

    @Test
    fun `default momentum settings read as auto with no tags left out`() {
        composeRule.setContent {
            AkonTheme { GeneralContent(withMomentum(MomentumSettings.DEFAULT), SettingsActions()) }
        }

        composeRule.onNodeWithText("Auto, no tags left out").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `a custom amount saved in another currency reads as auto`() {
        composeRule.setContent {
            AkonTheme {
                GeneralContent(withMomentum(MomentumSettings(250_000L, "USD", listOf(RENT_ID))), SettingsActions())
            }
        }

        composeRule.onNodeWithText("Auto, 1 tag left out").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun reportsGroup() = captureRoboImage("src/test/screenshots/t100-momentum-settings-general.png") {
        AkonTheme(themeMode = ThemeMode.Dark) {
            GeneralContent(
                withMomentum(MomentumSettings(250_000L, "PHP", listOf(RENT_ID, BILLS_ID))),
                SettingsActions(),
            )
        }
    }
}
