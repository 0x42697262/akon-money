package com.wineff.akonmoney.ui.feature.sync

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.testing.textOverflows
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKey
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.hub.SyncActions
import com.wineff.akonmoney.ui.feature.sync.hub.SyncContent
import com.wineff.akonmoney.ui.feature.sync.hub.SyncHubState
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

    private fun assertNotClipped(vararg labels: Int) = labels.map(resources::getString).forEach { label ->
        assertFalse(
            composeRule.onNodeWithText(label, useUnmergedTree = true).textOverflows(singleLine = false),
            "$label is clipped",
        )
    }

    @Test
    fun `the intro's buttons are not clipped at 200 percent text`() {
        composeRule.setContent {
            AkonTheme {
                SyncContent(
                    SyncHubState(LoadState.Content, status(SyncState.SignedOut)),
                    TextFieldState(),
                    TextFieldState(),
                    TextFieldState(),
                    SERVER,
                    SyncActions(),
                )
            }
        }
        assertNotClipped(R.string.sync_create_title, R.string.sync_intro_sign_in)
    }

    @Test
    fun `the recovery key's actions are not clipped at 200 percent text`() {
        composeRule.setContent {
            AkonTheme {
                SyncContent(
                    SyncHubState(LoadState.Content, status(), key = RecoveryKeyUi(RecoveryKey(KEY.toCharArray()))),
                    TextFieldState(),
                    TextFieldState(),
                    TextFieldState(),
                    SERVER,
                    SyncActions(),
                )
            }
        }
        assertNotClipped(R.string.sync_key_stored, R.string.sync_key_copy, R.string.sync_key_print)
    }
}
