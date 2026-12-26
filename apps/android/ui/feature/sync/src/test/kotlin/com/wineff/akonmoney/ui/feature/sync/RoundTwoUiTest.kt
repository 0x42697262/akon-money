package com.wineff.akonmoney.ui.feature.sync

import android.content.ClipboardManager
import android.text.InputType
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.SettingScreen
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.KeyActions
import com.wineff.akonmoney.ui.feature.sync.common.KeyLostPage
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKey
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountContent
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountScreen
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountViewModel
import com.wineff.akonmoney.ui.feature.sync.create.CreateActions
import com.wineff.akonmoney.ui.feature.sync.create.CreateFields
import com.wineff.akonmoney.ui.feature.sync.create.CreateStage
import com.wineff.akonmoney.ui.feature.sync.create.CreateState
import com.wineff.akonmoney.ui.feature.sync.create.OversizedDialog
import com.wineff.akonmoney.ui.feature.sync.hub.DevicesUi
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
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverScreen
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverStage
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverState
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverViewModel
import com.wineff.akonmoney.ui.feature.sync.reset.ResetActions
import com.wineff.akonmoney.ui.feature.sync.reset.ResetFields
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerContent
import com.wineff.akonmoney.ui.feature.sync.reset.ResetStage
import com.wineff.akonmoney.ui.feature.sync.reset.ResetState
import com.wineff.akonmoney.ui.feature.sync.signin.SignInActions
import com.wineff.akonmoney.ui.feature.sync.signin.SignInContent
import com.wineff.akonmoney.ui.feature.sync.signin.SignInScreen
import com.wineff.akonmoney.ui.feature.sync.signin.SignInStage
import com.wineff.akonmoney.ui.feature.sync.signin.SignInState
import com.wineff.akonmoney.ui.feature.sync.signin.SignInViewModel
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog
import java.time.ZoneId
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private fun blank() = TextFieldState()

private val SIGNED_IN = SyncHubState(LoadState.Content, status(), devices = DevicesUi.Hidden)

private class RecordingNavigator : RouteNavigator {
    val backTo = mutableListOf<Route>()
    var backs = 0

    override fun navigate(route: Route) = Unit

    override fun back() {
        backs += 1
    }

    override fun backTo(route: Route) {
        backTo += route
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class RoundTwoUiTest {
    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun show(content: @Composable () -> Unit) {
        composeRule.setContent { AkonTheme { content() } }
        composeRule.waitForIdle()
    }

    private fun secure(): Boolean =
        composeRule.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun pressBack() {
        composeRule.runOnUiThread { composeRule.activity.onBackPressedDispatcher.onBackPressed() }
        composeRule.waitForIdle()
    }

    private fun upButtons() = composeRule.onAllNodes(hasContentDescription("Navigate up") and hasClickAction())
        .fetchSemanticsNodes().size

    @Test
    fun `the recovery key page offers no copy and never touches the clipboard`() {
        show {
            SyncContent(
                SIGNED_IN.copy(key = RecoveryKeyUi(RecoveryKey(KEY.toCharArray()))),
                blank(),
                blank(),
                blank(),
                SERVER,
                SyncActions(),
            )
        }
        assertEquals(0, composeRule.onAllNodes(hasText("Copy", ignoreCase = true)).fetchSemanticsNodes().size)
        composeRule.onNodeWithTag(TestTags.SYNC_KEY_STORED).performClick()
        val clipboard = composeRule.activity.getSystemService(ClipboardManager::class.java)
        assertFalse(clipboard.hasPrimaryClip())
    }

    @Test
    fun `back on the recovery key page asks before leaving`() {
        var asked = 0
        show {
            SyncContent(
                SIGNED_IN.copy(key = RecoveryKeyUi(RecoveryKey(KEY.toCharArray()))),
                blank(),
                blank(),
                blank(),
                SERVER,
                SyncActions(key = KeyActions(onAskLeave = { asked += 1 })),
            )
        }
        pressBack()
        assertEquals(1, asked)
        assertFalse(composeRule.activity.isFinishing)
    }

    @Test
    fun `back is held while the first sync runs`() {
        show {
            CreateAccountContent(
                CreateState("juan", CreateStage.Syncing(FirstSync.Running(FirstSyncDirection.Upload, Arrival.Created))),
                CreateFields(blank(), blank(), blank()),
                SERVER,
                CreateActions(),
            )
        }
        pressBack()
        assertFalse(composeRule.activity.isFinishing)
    }

    @Test
    fun `back is held while an account call runs`() {
        val busyPages: List<@Composable () -> Unit> =
            listOf(
                {
                    CreateAccountContent(
                        CreateState("juan", CreateStage.Form(busy = true)),
                        CreateFields(blank(), blank(), blank()),
                        SERVER,
                        CreateActions(),
                    )
                },
                {
                    ResetServerContent(
                        ResetState(stage = ResetStage.Form(busy = true)),
                        ResetFields(blank(), blank(), blank(), blank()),
                        "juan",
                        SERVER,
                        ResetActions(),
                    )
                },
                {
                    ChangePassphraseContent(
                        ChangePassphraseState(busy = true),
                        ChangePassphraseFields(blank(), blank(), blank()),
                        ChangePassphraseActions(),
                    )
                },
                {
                    SignInContent(
                        SignInState("juan", SignInStage.Form(busy = true)),
                        blank(),
                        blank(),
                        SERVER,
                        SignInActions(),
                    )
                },
                { KeyLostPage(blank(), busy = true, error = null, onMakeKey = {}, onLater = {}) },
            )
        var page by mutableIntStateOf(0)
        show { busyPages[page]() }
        busyPages.indices.forEach { index ->
            page = index
            composeRule.waitForIdle()
            assertEquals(0, upButtons(), "page $index")
            pressBack()
            assertFalse(composeRule.activity.isFinishing, "page $index")
        }
    }

    @Test
    fun `recovery's new passphrase and the suggestion after it block screenshots`() {
        var stage by mutableStateOf<RecoverStage>(RecoverStage.NewPassphrase())
        show {
            RecoverContent(
                RecoverState("juan", stage),
                RecoverFields(blank(), blank(), blank(), blank()),
                SERVER,
                RecoverActions(),
            )
        }
        assertTrue(secure(), "new passphrase")
        stage = RecoverStage.AfterRecovery(Arrival.Joined(null))
        composeRule.waitForIdle()
        assertTrue(secure(), "after recovery")
    }

    @Test
    fun `every passphrase field asks for a password keyboard without autocorrect`() {
        lateinit var view: View
        val pages: List<Pair<String, @Composable () -> Unit>> =
            listOf(
                TestTags.SYNC_PASSPHRASE to {
                    CreateAccountContent(
                        CreateState("juan"),
                        CreateFields(blank(), blank(), blank()),
                        SERVER,
                        CreateActions(),
                    )
                },
                TestTags.SYNC_PASSPHRASE_CONFIRM to {
                    CreateAccountContent(
                        CreateState("juan"),
                        CreateFields(blank(), blank(), blank()),
                        SERVER,
                        CreateActions(),
                    )
                },
                TestTags.SYNC_PASSPHRASE to
                    { SignInContent(SignInState("juan"), blank(), blank(), SERVER, SignInActions()) },
                TestTags.SYNC_CURRENT_PASSPHRASE to {
                    ChangePassphraseContent(
                        ChangePassphraseState(),
                        ChangePassphraseFields(blank(), blank(), blank()),
                        ChangePassphraseActions(),
                    )
                },
                TestTags.SYNC_DIALOG_PASSPHRASE to {
                    SyncContent(
                        SIGNED_IN.copy(dialog = SyncDialog.RotateKeys),
                        blank(),
                        blank(),
                        blank(),
                        SERVER,
                        SyncActions(),
                    )
                },
            )
        var page by mutableIntStateOf(0)
        composeRule.setContent {
            view = LocalView.current
            AkonTheme { pages[page].second() }
        }
        pages.forEachIndexed { index, (tag, _) ->
            page = index
            composeRule.waitForIdle()
            composeRule.onNodeWithTag(tag, useUnmergedTree = true).performClick()
            composeRule.waitForIdle()
            val info = EditorInfo()
            val dialogView = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }?.window?.decorView
            val focused = dialogView?.findFocus() ?: view.rootView.findFocus() ?: view
            assertNotNull(focused.onCreateInputConnection(info), "no input connection on page $index")
            val variation = info.inputType and InputType.TYPE_MASK_VARIATION
            assertEquals(InputType.TYPE_TEXT_VARIATION_PASSWORD, variation, "page $index variation")
            assertEquals(0, info.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT, "page $index autocorrect")
        }
    }

    @Test
    fun `the sign-out warning says that signing in again replaces the unsynced changes`() {
        show {
            SyncContent(
                SIGNED_IN.copy(status = status(unpushed = 3), dialog = SyncDialog.SignOut(discard = true)),
                blank(),
                blank(),
                blank(),
                SERVER,
                SyncActions(),
            )
        }
        composeRule.onNodeWithText("Signing in again replaces", substring = true).assertExists()
    }

    @Test
    fun `a wrong passphrase in a passphrase dialog names only the passphrase`() {
        show {
            SyncContent(
                SIGNED_IN.copy(dialog = SyncDialog.RotateKeys, dialogError = ErrorCode.SyncLoginFailed),
                blank(),
                blank(),
                blank(),
                SERVER,
                SyncActions(),
            )
        }
        composeRule.onNodeWithText("That passphrase isn’t right").assertExists()
        assertEquals(0, composeRule.onAllNodes(hasText("account name", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun `a re-join with nothing kept does not count zero changes`() {
        show {
            CreateAccountContent(
                CreateState(
                    "juan",
                    CreateStage.Syncing(FirstSync.Done(FirstSyncDirection.Download, Arrival.Rejoined(0, 0, 0), 0, 0)),
                ),
                CreateFields(blank(), blank(), blank()),
                SERVER,
                CreateActions(),
            )
        }
        assertEquals(0, composeRule.onAllNodes(hasText("0 changes", substring = true)).fetchSemanticsNodes().size)
    }

    @Test
    fun `a failed sync shows its reason and the waiting changes on their own lines`() {
        show {
            SyncContent(
                SIGNED_IN.copy(status = status(unpushed = 3), activity = SyncActivity.Failed(ErrorCode.SyncAppTooOld)),
                blank(),
                blank(),
                blank(),
                SERVER,
                SyncActions(),
            )
        }
        composeRule.onNodeWithText("3 changes waiting to sync").assertExists()
    }

    @Test
    fun `a live oversized setting names its screen and cannot be removed, a retired one asks first`() {
        var confirming by mutableStateOf<String?>(null)
        show {
            CreateAccountContent(
                CreateState(
                    "juan",
                    CreateStage.Form(error = ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting)),
                    MeterUi(),
                    oversized =
                    OversizedDialog(
                        listOf(
                            OversizedValue(
                                SyncEntityKind.Setting,
                                "akon-money.categories",
                                screen = SettingScreen.Tags,
                            ),
                            OversizedValue(
                                SyncEntityKind.Setting,
                                "akon-money:metrics:impulse-cats:v1",
                                removable = true,
                            ),
                        ),
                        confirming = confirming,
                    ),
                ),
                CreateFields(blank(), blank(), blank()),
                SERVER,
                CreateActions(onAskRemoveSetting = { confirming = it }),
            )
        }
        assertEquals(
            0,
            composeRule.onAllNodes(hasText("akon-money.categories", substring = true)).fetchSemanticsNodes().size,
        )
        composeRule.onNodeWithText("Tags", substring = true).assertExists()
        assertEquals(
            0,
            composeRule.onAllNodes(hasTestTag(TestTags.SYNC_REMOVE_SETTING_PREFIX + "akon-money.categories"))
                .fetchSemanticsNodes().size,
        )
        assertNull(confirming)
        composeRule.onNodeWithTag(
            TestTags.SYNC_REMOVE_SETTING_PREFIX + "akon-money:metrics:impulse-cats:v1",
        ).performClick()
        composeRule.waitForIdle()
        val asked: String? = confirming
        assertEquals("akon-money:metrics:impulse-cats:v1", asked)
        composeRule.onNodeWithTag(TestTags.SYNC_REMOVE_SETTING_CONFIRM).assertExists()
    }

    @Test
    fun `finishing a nested flow returns to the sync page, not to the form under it`() {
        val navigator = RecordingNavigator()
        val factory = PresetFactory(SAVED_ARRIVAL)
        var screen by mutableIntStateOf(0)
        val screens: List<@Composable () -> Unit> =
            listOf({ SignInScreen(Route.SyncSignIn("juan")) }, { RecoverScreen(Route.SyncRecover("juan")) })
        composeRule.setContent {
            AkonTheme {
                CompositionLocalProvider(
                    LocalViewModelFactory provides factory,
                    LocalRouteNavigator provides navigator,
                ) {
                    screens[screen]()
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnUiThread { factory.signIn?.finish() }
        composeRule.waitForIdle()
        screen = 1
        composeRule.waitForIdle()
        composeRule.runOnUiThread { factory.recover?.finish() }
        composeRule.waitForIdle()
        assertEquals(listOf<Route>(Route.Sync, Route.Sync), navigator.backTo)
        assertEquals(0, navigator.backs)
    }
}

private val SAVED_ARRIVAL =
    mapOf<String, Any?>(
        "sync_sign_in_arrival" to Arrival.Joined(null),
        "sync_recover_arrival" to Arrival.Recovered(null),
    )

private class PresetFactory(private val saved: Map<String, Any?>) : ViewModelProvider.Factory {
    var signIn: SignInViewModel? = null
    var recover: RecoverViewModel? = null

    override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
        val handle = SavedStateHandle(saved)
        return when (modelClass) {
            SignInViewModel::class.java ->
                modelClass.cast(SignInViewModel(handle, FakeSync(status()), "juan").also { signIn = it })!!

            RecoverViewModel::class.java ->
                modelClass.cast(RecoverViewModel(handle, FakeSync(status()), "juan").also { recover = it })!!

            else -> error(modelClass.name)
        }
    }
}
