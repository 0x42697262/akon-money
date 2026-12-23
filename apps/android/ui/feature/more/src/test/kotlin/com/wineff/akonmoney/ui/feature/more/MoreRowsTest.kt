package com.wineff.akonmoney.ui.feature.more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class MoreRowsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `income lives in the lifestyle inflation report, not in More`() {
        compose.setContent {
            AkonTheme {
                MoreContent(
                    state = MoreState(load = LoadState.Content, expenseCount = 1, tagCount = 1, categoryCount = 1),
                    actions = MoreActions(),
                    versionName = "1.0.0",
                    showGallery = false,
                )
            }
        }
        compose.onNodeWithText("Income").assertDoesNotExist()
        listOf(MoreItem.Tags, MoreItem.Backup, MoreItem.Settings, MoreItem.DebugLog, MoreItem.About).forEach {
            compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + it.name.lowercase()).assertExists()
        }
    }

    @Test
    fun `the needs a date row shows only while an expense needs a date and opens its screen`() {
        var state by mutableStateOf(
            MoreState(load = LoadState.Content, expenseCount = 1, tagCount = 1, categoryCount = 1),
        )
        val opened = mutableListOf<MoreItem>()
        compose.setContent {
            AkonTheme {
                MoreContent(
                    state = state,
                    actions = MoreActions(onOpen = { opened += it }),
                    versionName = "1.0.0",
                    showGallery = false,
                )
            }
        }
        val row = TestTags.MORE_ROW_PREFIX + MoreItem.NeedsDate.name.lowercase()
        compose.onNodeWithTag(row).assertDoesNotExist()

        state = state.copy(undatedCount = 2)
        compose.onNodeWithTag(row).assertExists()
        compose.onNodeWithText("2 expenses have a date the app can’t read").assertExists()
        compose.onNodeWithTag(row).performClick()
        assertEquals(listOf(MoreItem.NeedsDate), opened)

        state = state.copy(load = LoadState.Error)
        compose.onNodeWithTag(row).assertDoesNotExist()
    }
}
