package com.wineff.akonmoney.ui.feature.backup

import android.content.Context
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import com.wineff.akonmoney.ui.core.R as CoreR

private fun restoring(signedIn: Boolean) = BackupState(
    load = LoadState.Content,
    dialog = BackupDialog.ConfirmRestore("content://backup.db", BackupSummary(2_169, 41, 5)),
    signedIn = signedIn,
)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class BackupRestoreWarningTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val warning =
        ApplicationProvider.getApplicationContext<Context>().resources.getString(CoreR.string.restore_signed_in)

    @Test
    fun `a signed-in restore warns that it replaces the data on every signed-in device`() {
        composeRule.setContent { AkonTheme { BackupContent(restoring(signedIn = true), BackupActions()) } }
        composeRule.onNodeWithText(warning).assertIsDisplayed()
    }

    @Test
    fun `a signed-out restore does not`() {
        composeRule.setContent { AkonTheme { BackupContent(restoring(signedIn = false), BackupActions()) } }
        assertEquals(0, composeRule.onAllNodes(hasText(warning)).fetchSemanticsNodes().size)
    }
}
