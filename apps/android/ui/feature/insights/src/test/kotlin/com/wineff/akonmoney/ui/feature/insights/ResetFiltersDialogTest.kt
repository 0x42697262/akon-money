package com.wineff.akonmoney.ui.feature.insights

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ResetFiltersDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    private val asking =
        InsightsState(load = LoadState.Empty, empty = true, dialog = InsightsDialog.ConfirmResetFilters(GroupBy.Tag))

    @Test
    fun `the reset dialog names what it resets and Reset confirms once`() {
        var confirms = 0
        var dismissals = 0
        composeRule.setContent {
            AkonTheme {
                InsightsContent(
                    asking,
                    InsightsActions(onConfirmReset = { confirms++ }, onDismiss = { dismissals++ }),
                )
            }
        }

        composeRule.onNodeWithText(resources.getString(R.string.insights_filters_reset_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.insights_filters_reset_text)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.RESET_SETTING_CONFIRM).performClick()
        assertEquals(1 to 0, confirms to dismissals)
    }

    @Test
    fun `Cancel on the reset dialog only dismisses it`() {
        var confirms = 0
        var dismissals = 0
        composeRule.setContent {
            AkonTheme {
                InsightsContent(
                    asking,
                    InsightsActions(onConfirmReset = { confirms++ }, onDismiss = { dismissals++ }),
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.RESET_SETTING_CANCEL).performClick()
        assertEquals(0 to 1, confirms to dismissals)
    }
}
