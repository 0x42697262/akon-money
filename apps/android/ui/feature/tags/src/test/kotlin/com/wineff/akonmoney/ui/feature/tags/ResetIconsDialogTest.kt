package com.wineff.akonmoney.ui.feature.tags

import android.content.Context
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

private const val RETRY_TAG_ID = 81L

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ResetIconsDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `the tag icon reset dialog says icons are cleared and Reset confirms once`() {
        var confirms = 0
        var dismissals = 0
        composeRule.setContent {
            AkonTheme {
                TagsContent(
                    state =
                    TagsState(
                        load = LoadState.Content,
                        dialog = TagsDialog.ConfirmResetIcons(IconRetry(RETRY_TAG_ID, icon = null)),
                    ),
                    actions = TagsActions(onConfirmResetIcons = { confirms++ }, onDismiss = { dismissals++ }),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }

        composeRule.onNodeWithText(resources.getString(R.string.tags_icons_reset_title)).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(R.string.tags_icons_reset_text)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.RESET_SETTING_CONFIRM).performClick()
        assertEquals(1 to 0, confirms to dismissals)
    }
}
