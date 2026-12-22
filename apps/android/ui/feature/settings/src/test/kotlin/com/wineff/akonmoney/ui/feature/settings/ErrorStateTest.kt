package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogActions
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogContent
import com.wineff.akonmoney.ui.feature.settings.advanced.DebugLogState
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsActions
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsContent
import com.wineff.akonmoney.ui.feature.settings.currency.CurrencySettingsState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ErrorStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun assertSubPageShowsError(route: Route) {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                SettingsRouteContent(
                    route,
                    SettingsState(load = LoadState.Error),
                    SettingsActions(onRetry = {
                        retries++
                    }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `appearance shows the error screen and its retry calls back`() =
        assertSubPageShowsError(Route.SettingsAppearance)

    @Test
    fun `general shows the error screen and its retry calls back`() = assertSubPageShowsError(Route.SettingsGeneral)

    @Test
    fun `tag settings show the error screen and its retry calls back`() = assertSubPageShowsError(Route.SettingsTags)

    @Test
    fun `currency settings show the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                CurrencySettingsContent(
                    CurrencySettingsState(load = LoadState.Error),
                    CurrencySettingsActions(onRetry = { retries++ }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `the debug log shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                DebugLogContent(DebugLogState(load = LoadState.Error), DebugLogActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }
}
