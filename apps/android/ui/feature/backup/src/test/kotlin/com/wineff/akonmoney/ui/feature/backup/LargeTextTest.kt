package com.wineff.akonmoney.ui.feature.backup

import android.content.Context
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import kotlin.test.assertFalse

private const val LARGE_TEXT_SCALE = 2f

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi", fontScale = LARGE_TEXT_SCALE)
class LargeTextTest {
    @get:Rule
    val composeRule = createComposeRule()

    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `backup button labels are not clipped at 200 percent text`() {
        composeRule.setContent { AkonTheme { BackupContent(BackupState(load = LoadState.Content), BackupActions()) } }

        listOf(R.string.backup_create, R.string.backup_restore).map(resources::getString).forEach { label ->
            assertFalse(
                composeRule.onNodeWithText(label, useUnmergedTree = true).textOverflows(singleLine = false),
                "$label is clipped",
            )
        }
    }
}
