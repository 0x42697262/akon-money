package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse

private const val LARGE_TEXT_SCALE = 2f
private const val CREATE_LABEL = "Create backup"
private const val RESTORE_LABEL = "Restore…"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class LargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `backup button labels are not clipped at 200 percent text`() {
        composeRule.setContent { AkonTheme { BackupContent(BackupState(load = LoadState.Content), BackupActions()) } }

        listOf(CREATE_LABEL, RESTORE_LABEL).forEach { label ->
            assertFalse(composeRule.onNodeWithText(label, useUnmergedTree = true).textOverflows(), "$label is clipped")
        }
    }
}
