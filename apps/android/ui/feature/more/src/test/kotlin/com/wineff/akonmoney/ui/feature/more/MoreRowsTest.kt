package com.wineff.akonmoney.ui.feature.more

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class MoreRowsTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `income stays hidden until lifestyle inflation ships`() {
        compose.setContent {
            AkonTheme {
                MoreContent(
                    state = MoreState(loading = false, expenseCount = 1, tagCount = 1, categoryCount = 1),
                    actions = MoreActions(),
                    versionName = "1.0.0",
                    showGallery = false,
                )
            }
        }
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + MoreItem.Income.name.lowercase()).assertDoesNotExist()
        listOf(MoreItem.Tags, MoreItem.Backup, MoreItem.Settings, MoreItem.DebugLog, MoreItem.About).forEach {
            compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + it.name.lowercase()).assertExists()
        }
    }
}
