package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w400dp-h1600dp")
class PayeeTagSettingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `tags offers usual tags by default and each mode with its description`() {
        val chosen = mutableListOf<PayeeTagMode>()
        val state = SettingsState(load = LoadState.Content, preferences = Preferences())
        composeRule.setContent {
            AkonTheme { TagsSettingsContent(state, SettingsActions(onPayeeTagMode = { chosen += it })) }
        }

        composeRule.onNodeWithText(text(R.string.settings_payee_tags_usual)).assertExists()
        composeRule.onNodeWithText(text(R.string.settings_payee_tags)).performClick()
        composeRule.onNodeWithText(text(R.string.settings_payee_tags_usual_summary)).assertExists()
        composeRule.onNodeWithText(text(R.string.settings_payee_tags_most_used_summary)).assertExists()
        composeRule.onNodeWithText(text(R.string.settings_payee_tags_common_set_summary)).assertExists()
        composeRule.onNodeWithText(text(R.string.settings_payee_tags_common_set)).performClick()

        assertEquals(listOf(PayeeTagMode.MostCommonSet), chosen)
    }
}
