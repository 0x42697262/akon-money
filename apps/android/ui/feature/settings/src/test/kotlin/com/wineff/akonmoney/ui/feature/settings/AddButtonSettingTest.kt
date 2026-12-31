package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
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
class AddButtonSettingTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun text(id: Int) = RuntimeEnvironment.getApplication().getString(id)

    @Test
    fun `general offers the bottom sheet by default and switches the Add button to the speed dial`() {
        val chosen = mutableListOf<AddButtonStyle>()
        val state = SettingsState(load = LoadState.Content, preferences = Preferences())
        composeRule.setContent {
            AkonTheme { GeneralContent(state, SettingsActions(onAddButtonStyle = { chosen += it })) }
        }

        composeRule.onNodeWithText(text(R.string.settings_add_button)).performScrollTo()
        composeRule.onNodeWithText(text(R.string.settings_add_button_sheet)).assertExists()
        composeRule.onNodeWithText(text(R.string.settings_add_button)).performClick()
        composeRule.onNodeWithText(text(R.string.settings_add_button_dial)).performClick()

        assertEquals(listOf(AddButtonStyle.SpeedDial), chosen)
    }
}
