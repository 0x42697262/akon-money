package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.editor.add.AddActions
import com.wineff.akonmoney.ui.feature.editor.add.AddContent
import com.wineff.akonmoney.ui.feature.editor.add.AddState
import com.wineff.akonmoney.ui.feature.editor.edit.EditActions
import com.wineff.akonmoney.ui.feature.editor.edit.EditContent
import com.wineff.akonmoney.ui.feature.editor.edit.EditState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.LocalDate
import kotlin.test.assertEquals

private val ERROR_TODAY: LocalDate = LocalDate.of(2026, 11, 14)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class ErrorStateTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the add sheet shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                AddContent(AddState(today = ERROR_TODAY, load = LoadState.Error), AddActions(onRetry = { retries++ }))
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }

    @Test
    fun `the edit form shows the error screen and its retry calls back`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme {
                EditContent(
                    state = EditState(today = ERROR_TODAY, load = LoadState.Error),
                    actions = EditActions(onRetry = { retries++ }),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }

        composeRule.onNodeWithTag(TestTags.ERROR_SCREEN).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retries)
    }
}
