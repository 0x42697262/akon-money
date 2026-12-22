package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertTrue

private const val BREAKDOWN_LABEL = "Breakdown groups by"
private const val OLD_LABEL = "Where it went groups by"

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp")
class BreakdownLabelTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the breakdown grouping row names the Breakdown page`() {
        composeRule.setContent {
            AkonTheme {
                GeneralContent(SettingsState(load = LoadState.Content, preferences = Preferences()), SettingsActions())
            }
        }

        composeRule.onNodeWithText(BREAKDOWN_LABEL).assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithText(OLD_LABEL).fetchSemanticsNodes().isEmpty())
    }
}
