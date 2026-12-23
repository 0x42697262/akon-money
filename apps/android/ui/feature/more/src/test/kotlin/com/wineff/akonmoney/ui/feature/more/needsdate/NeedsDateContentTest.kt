package com.wineff.akonmoney.ui.feature.more.needsdate

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals
import com.wineff.akonmoney.ui.core.theme.ThemeMode as UiThemeMode

private val ROWS =
    listOf(
        UndatedRow(4, "$12.50", listOf("Travel", "Coffee"), "Airport taxi", "+12026-07-08"),
        UndatedRow(9, "₱245.00", listOf("Daily Food"), "", "-0001-01-01"),
        UndatedRow(11, "₱80.00", listOf(), "Snacks", ""),
    )

private val CONTENT = NeedsDateState(load = LoadState.Content, rows = ROWS)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class NeedsDateContentTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `each row shows what it was saved as and its button picks that row`() {
        val picked = mutableListOf<Long>()
        compose.setContent { AkonTheme { NeedsDateContent(CONTENT, NeedsDateActions(onPick = { picked += it })) } }

        compose.onNodeWithText("Saved as: +12026-07-08").assertExists()
        compose.onNodeWithText("Saved as: -0001-01-01").assertExists()
        compose.onNodeWithText("Saved as: (blank)").assertExists()
        compose.onNodeWithText("Travel, Coffee").assertExists()
        compose.onNodeWithText("No tags").assertExists()
        compose.onNodeWithText("Airport taxi").assertExists()
        compose.onNodeWithTag(TestTags.NEEDS_DATE_SET_PREFIX + 9).performClick()

        assertEquals(listOf(9L), picked)
    }

    @Test
    fun `the picked row opens a date picker whose save waits for a day`() {
        var dismissed = 0
        compose.setContent {
            AkonTheme {
                NeedsDateContent(
                    CONTENT.copy(dialog = NeedsDateDialog.PickDate(4)),
                    NeedsDateActions(onDismiss = { dismissed++ }),
                )
            }
        }

        compose.onNodeWithTag(TestTags.NEEDS_DATE_PICKER).assertExists()
        compose.onNodeWithTag(TestTags.NEEDS_DATE_PICKER_CONFIRM).assertIsNotEnabled()
        compose.onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissed)
    }

    @Test
    fun `saving disables every set date button`() {
        compose.setContent { AkonTheme { NeedsDateContent(CONTENT.copy(saving = true), NeedsDateActions()) } }

        ROWS.forEach { compose.onNodeWithTag(TestTags.NEEDS_DATE_SET_PREFIX + it.id).assertIsNotEnabled() }
    }

    @Test
    fun `empty and error states replace the list`() {
        var state by mutableStateOf(NeedsDateState(load = LoadState.Empty))
        var retried = 0
        compose.setContent { AkonTheme { NeedsDateContent(state, NeedsDateActions(onRetry = { retried++ })) } }

        compose.onNodeWithTag(TestTags.NEEDS_DATE_EMPTY).assertExists()
        compose.onNodeWithTag(TestTags.NEEDS_DATE_LIST).assertDoesNotExist()
        state = NeedsDateState(load = LoadState.Error)
        compose.onNodeWithTag(TestTags.ERROR_RETRY).performClick()
        assertEquals(1, retried)
    }
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class NeedsDateScreenshotTest {
    @Test
    fun needsDateLight() {
        captureRoboImage("src/test/screenshots/needs-date-light.png") {
            AkonTheme(themeMode = UiThemeMode.Light) { NeedsDateContent(CONTENT, NeedsDateActions()) }
        }
    }

    @Test
    fun needsDateDark() {
        captureRoboImage("src/test/screenshots/needs-date-dark.png") {
            AkonTheme(themeMode = UiThemeMode.Dark) { NeedsDateContent(CONTENT, NeedsDateActions()) }
        }
    }
}
