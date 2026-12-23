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

private const val GROUPING_LABEL = "Group spending by"
private val OLD_LABELS = listOf("Where it went groups by", "Breakdown groups by")

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp")
class BreakdownLabelTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the grouping row names spending, not one page`() {
        composeRule.setContent {
            AkonTheme {
                GeneralContent(SettingsState(load = LoadState.Content, preferences = Preferences()), SettingsActions())
            }
        }

        composeRule.onNodeWithText(GROUPING_LABEL).assertIsDisplayed()
        OLD_LABELS.forEach { old -> assertTrue(composeRule.onAllNodesWithText(old).fetchSemanticsNodes().isEmpty()) }
    }
}
