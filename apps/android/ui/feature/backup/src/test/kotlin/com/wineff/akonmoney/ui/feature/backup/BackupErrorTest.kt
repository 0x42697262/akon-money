package com.wineff.akonmoney.ui.feature.backup

import android.content.Context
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
import com.wineff.akonmoney.ui.core.R as CoreR

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class BackupErrorTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `a failed database read keeps backup and restore and shows the inline retry row`() {
        var retries = 0
        composeRule.setContent {
            AkonTheme { BackupContent(BackupState(load = LoadState.Error), BackupActions(onRetry = { retries++ })) }
        }

        composeRule.onNodeWithTag(TestTags.BACKUP_CREATE).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.BACKUP_RESTORE).assertIsDisplayed()
        composeRule.onNodeWithText(resources.getString(CoreR.string.error_load_row)).assertIsDisplayed()
        composeRule.onNodeWithTag(TestTags.ERROR_RETRY).performClick()

        assertEquals(1, retries)
    }
}
