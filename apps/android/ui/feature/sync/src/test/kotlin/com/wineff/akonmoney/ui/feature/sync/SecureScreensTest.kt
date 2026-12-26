package com.wineff.akonmoney.ui.feature.sync

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKey
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountContent
import com.wineff.akonmoney.ui.feature.sync.create.CreateActions
import com.wineff.akonmoney.ui.feature.sync.create.CreateFields
import com.wineff.akonmoney.ui.feature.sync.create.CreateStage
import com.wineff.akonmoney.ui.feature.sync.create.CreateState
import com.wineff.akonmoney.ui.feature.sync.hub.SyncActions
import com.wineff.akonmoney.ui.feature.sync.hub.SyncContent
import com.wineff.akonmoney.ui.feature.sync.hub.SyncDialog
import com.wineff.akonmoney.ui.feature.sync.hub.SyncHubState
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseActions
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseContent
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseFields
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseState
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverActions
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverContent
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverFields
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverState
import com.wineff.akonmoney.ui.feature.sync.reset.ResetActions
import com.wineff.akonmoney.ui.feature.sync.reset.ResetFields
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerContent
import com.wineff.akonmoney.ui.feature.sync.reset.ResetState
import com.wineff.akonmoney.ui.feature.sync.signin.SignInActions
import com.wineff.akonmoney.ui.feature.sync.signin.SignInContent
import com.wineff.akonmoney.ui.feature.sync.signin.SignInState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun blank() = TextFieldState()

private val SIGNED_IN = SyncHubState(LoadState.Content, status())

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class SecureScreensTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun secure(): Boolean =
        composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun assertSecureWhileShown(screen: @Composable () -> Unit) {
        var showing by mutableStateOf(true)
        composeRule.setContent { AkonTheme { if (showing) screen() else Text(text = SERVER) } }
        composeRule.waitForIdle()
        assertTrue(secure(), "screenshots are not blocked")
        showing = false
        composeRule.waitForIdle()
        assertFalse(secure(), "screenshots stay blocked after the screen left")
    }

    @Test
    fun `the recovery key screen blocks screenshots only while it is shown`() = assertSecureWhileShown {
        SyncContent(
            SIGNED_IN.copy(key = RecoveryKeyUi(RecoveryKey(KEY.toCharArray()))),
            blank(),
            blank(),
            blank(),
            SERVER,
            SyncActions(),
        )
    }

    @Test
    fun `creating an account blocks screenshots`() = assertSecureWhileShown {
        CreateAccountContent(CreateState(), CreateFields(blank(), blank(), blank()), SERVER, CreateActions())
    }

    @Test
    fun `a lost key's passphrase prompt blocks screenshots`() = assertSecureWhileShown {
        CreateAccountContent(
            CreateState(stage = CreateStage.KeyLost()),
            CreateFields(blank(), blank(), blank()),
            SERVER,
            CreateActions(),
        )
    }

    @Test
    fun `signing in blocks screenshots`() = assertSecureWhileShown {
        SignInContent(SignInState(), blank(), blank(), SERVER, SignInActions())
    }

    @Test
    fun `recovery blocks screenshots`() = assertSecureWhileShown {
        RecoverContent(RecoverState(), RecoverFields(blank(), blank(), blank(), blank()), SERVER, RecoverActions())
    }

    @Test
    fun `a passphrase change blocks screenshots`() = assertSecureWhileShown {
        ChangePassphraseContent(
            ChangePassphraseState(),
            ChangePassphraseFields(blank(), blank(), blank()),
            ChangePassphraseActions(),
        )
    }

    @Test
    fun `a server reset blocks screenshots`() = assertSecureWhileShown {
        ResetServerContent(
            ResetState(),
            ResetFields(blank(), blank(), blank(), blank()),
            "juan",
            SERVER,
            ResetActions(),
        )
    }

    @Test
    fun `the status page itself can be captured, but a passphrase dialog over it cannot`() {
        var dialog by mutableStateOf<SyncDialog?>(null)
        composeRule.setContent {
            AkonTheme { SyncContent(SIGNED_IN.copy(dialog = dialog), blank(), blank(), blank(), SERVER, SyncActions()) }
        }
        composeRule.waitForIdle()
        assertFalse(secure())

        dialog = SyncDialog.RotateKeys
        composeRule.waitForIdle()
        val window = ShadowDialog.getLatestDialog().window
        assertTrue(window?.attributes?.flags?.and(WindowManager.LayoutParams.FLAG_SECURE) != 0)
    }
}
