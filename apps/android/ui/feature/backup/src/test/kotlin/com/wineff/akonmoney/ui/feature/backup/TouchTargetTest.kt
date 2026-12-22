package com.wineff.akonmoney.ui.feature.backup

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

private val MIN_TOUCH_TARGET = 48.dp

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class TouchTargetTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `backup and restore buttons are at least 48 dp tall`() {
        composeRule.setContent { AkonTheme { BackupContent(BackupState(load = LoadState.Content), BackupActions()) } }

        listOf(TestTags.BACKUP_CREATE, TestTags.BACKUP_RESTORE).forEach { tag ->
            composeRule.onNodeWithTag(tag).assertHeightIsAtLeast(MIN_TOUCH_TARGET)
        }
    }
}
