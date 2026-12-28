package com.wineff.akonmoney

import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.sync.AutomaticBackup
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SignInConfirmations
import com.wineff.akonmoney.domain.sync.SignInResult
import com.wineff.akonmoney.domain.sync.SignedUp
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncDevice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.domain.sync.ThirdPartyNotice
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.LocalRouteNavigator
import com.wineff.akonmoney.ui.core.navigation.LocalViewModelFactory
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.navigation.RouteExtras
import com.wineff.akonmoney.ui.core.navigation.RouteNavigator
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountScreen
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountViewModel
import com.wineff.akonmoney.ui.feature.sync.hub.SyncScreen
import com.wineff.akonmoney.ui.feature.sync.hub.SyncViewModel
import com.wineff.akonmoney.ui.feature.sync.signin.SignInScreen
import com.wineff.akonmoney.ui.feature.sync.signin.SignInViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.ZoneId

private const val TIMEOUT_MILLIS = 15_000L
private const val PASSPHRASE = "lantern orbit pickle seventeen"
private const val KEY = "ABCDE-FGHJK-MNPQR-STVWX-YZ012-34567-89ABC-DEFGH-JKMNP-QRSTV-WXY00"
private const val LAST_GROUP = "WXY00"
private const val NOT_USED = "not used in this flow"

private fun status(state: SyncState) = SyncStatus(state, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0)

private class DeviceSync(initial: SyncState) : SyncRepository {
    override val configured: Boolean = true
    override val serverAddress: String = "https://sync.example.org"
    val status = MutableStateFlow(status(initial))
    val calls = mutableListOf<String>()
    var confirmations = mutableListOf<SignInConfirmations>()
    var refuseFirstSignIn: ErrorCode? = ErrorCode.SyncSignInReplacesData

    private fun unused(): Nothing = throw DomainError.Validation(ErrorCode.SyncNotConfigured, NOT_USED)

    override fun status(): Flow<SyncStatus> = status

    override fun activity(): Flow<SyncActivity> = MutableStateFlow(SyncActivity.Idle)

    override suspend fun assessPassphrase(passphrase: CharArray, accountName: String) = if (passphrase.size < MIN) {
        PassphraseAssessment(ErrorCode.SyncPassphraseTooShort(MIN.toLong()), PassphraseStrength.Weak, 2.0, 0.0)
    } else {
        PassphraseAssessment(null, PassphraseStrength.Strong, 16.0, 1.0e10)
    }

    override suspend fun checkRecoveryKey(recoveryKey: CharArray) = Unit

    override suspend fun normalizeAccountName(accountName: String): String = accountName.trim()

    override suspend fun signUp(accountName: String, inviteCode: CharArray, passphrase: CharArray): SignedUp {
        calls += "signUp"
        status.value = status(SyncState.SignedIn)
        return SignedUp(KEY.toCharArray(), PassphraseStrength.Strong)
    }

    override suspend fun signIn(
        accountName: String,
        passphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult {
        calls += "signIn"
        confirmations += confirm
        refuseFirstSignIn?.let { code ->
            refuseFirstSignIn = null
            throw DomainError.Validation(code, NOT_USED)
        }
        return SignInResult.Joined("akon-money-before-sign-in-2026-11-15.db")
    }

    override suspend fun recover(
        accountName: String,
        recoveryKey: CharArray,
        newPassphrase: CharArray,
        confirm: SignInConfirmations,
    ): SignInResult = unused()

    override suspend fun confirmRecoveryKey(lastGroup: CharArray) {
        calls += "confirmKey"
        if (String(lastGroup) !=
            LAST_GROUP
        ) {
            throw DomainError.Validation(ErrorCode.SyncRecoveryKeyLastGroupWrong, NOT_USED)
        }
    }

    override suspend fun forgetShownRecoveryKey() = Unit

    override suspend fun replaceRecoveryKey(passphrase: CharArray): CharArray = KEY.toCharArray()

    override suspend fun changePassphrase(current: CharArray, new: CharArray, signOutOthers: Boolean) = unused()

    override suspend fun markRotationOwed(): Boolean {
        calls += "markOwed"
        return true
    }

    override suspend fun clearRotationOwed() {
        calls += "clearOwed"
    }

    override suspend fun rotateKeys(passphrase: CharArray): CharArray {
        calls += "rotate"
        return KEY.toCharArray()
    }

    override suspend fun devices(): List<SyncDevice> = listOf(
        SyncDevice("this-phone", 1_762_000_000_000, 1_763_200_000_000, current = true),
        SyncDevice("lost-phone", 1_763_000_000_000, 1_763_100_000_000, current = false),
    )

    override suspend fun revokeDevice(passphrase: CharArray, deviceId: String) {
        calls += "revoke:$deviceId"
    }

    override suspend fun deleteAccount(passphrase: CharArray) = unused()

    override suspend fun signOut(discardUnpushed: Boolean) = unused()

    override suspend fun resetServer(loginPassphrase: CharArray, newPassphrase: CharArray, keepConfirmed: Boolean) =
        unused()

    override suspend fun resetServerWithRecoveryKey(recoveryKey: CharArray, newPassphrase: CharArray) = unused()

    override suspend fun syncNow(): SyncActivity {
        calls += "syncNow"
        return SyncActivity.Done(0, 2)
    }

    override suspend fun requestSync() = Unit

    override fun schedule(): Flow<SyncSchedule> = MutableStateFlow(SyncSchedule())

    override suspend fun setSchedule(schedule: SyncSchedule) = Unit

    override suspend fun oversizedValues(): List<OversizedValue> = emptyList()

    override suspend fun removeSettingWithBackup(key: String): String = unused()

    override suspend fun automaticBackups(): List<AutomaticBackup> = emptyList()

    override suspend fun deleteAutomaticBackup(fileName: String) = unused()

    override suspend fun exportAutomaticBackup(fileName: String, target: FileLocation): Long = unused()

    override fun notices(): List<ThirdPartyNotice> = emptyList()

    private companion object {
        const val MIN = 12
    }
}

private class Recorder : RouteNavigator {
    val routes = mutableListOf<Route>()
    var backs = 0

    override fun navigate(route: Route) {
        routes += route
    }

    override fun back() {
        backs += 1
    }
}

@RunWith(AndroidJUnit4::class)
class SyncFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val navigator = Recorder()

    private fun secure(): Boolean =
        compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    private fun show(sync: SyncRepository, screen: @Composable () -> Unit) {
        val factory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                    val handle = extras.createSavedStateHandle()
                    val route = extras[RouteExtras.ROUTE]
                    val viewModel: ViewModel =
                        when (modelClass) {
                            SyncViewModel::class.java -> SyncViewModel(handle, sync, ZoneId.of("Asia/Manila"))

                            CreateAccountViewModel::class.java -> CreateAccountViewModel(handle, sync)

                            SignInViewModel::class.java ->
                                SignInViewModel(handle, sync, (route as? Route.SyncSignIn)?.accountName.orEmpty())

                            else -> error(modelClass.name)
                        }
                    return modelClass.cast(viewModel)!!
                }
            }
        compose.setContent {
            AkonTheme {
                CompositionLocalProvider(
                    LocalViewModelFactory provides factory,
                    LocalRouteNavigator provides navigator,
                ) {
                    screen()
                }
            }
        }
    }

    private fun waitFor(tag: String) =
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().isNotEmpty() }

    @Test
    fun creatingAnAccountShowsTheKeyBehindBlockedScreenshotsAndUploadsAfterTheLastGroup() {
        val sync = DeviceSync(SyncState.SignedOut)
        show(sync) { CreateAccountScreen() }
        assertTrue(secure())
        compose.onNodeWithTag(TestTags.SYNC_ACCOUNT_NAME).performTextInput("juan")
        compose.onNodeWithTag(TestTags.SYNC_PASSPHRASE).performTextInput(PASSPHRASE)
        compose.onNodeWithTag(TestTags.SYNC_PASSPHRASE_CONFIRM).performTextInput(PASSPHRASE)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasTestTag(TestTags.SYNC_SUBMIT) and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.SYNC_SUBMIT).performClick()

        waitFor(TestTags.SYNC_KEY_GROUPS)
        assertTrue(secure())
        compose.onNodeWithTag(TestTags.SYNC_KEY_STORED).performClick()
        waitFor(TestTags.SYNC_KEY_LAST_GROUP)
        compose.onNodeWithTag(TestTags.SYNC_KEY_LAST_GROUP).performTextInput(LAST_GROUP)
        compose.onNodeWithTag(TestTags.SYNC_KEY_CONFIRM).performClick()

        waitFor(TestTags.SYNC_DONE)
        assertFalse(secure())
        assertEquals(listOf("signUp", "confirmKey", "syncNow"), sync.calls)
        compose.onNodeWithTag(TestTags.SYNC_DONE).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) { navigator.backs == 1 }
    }

    @Test
    fun signingInOnAPhoneWithDataAsksBeforeReplacingItAndNamesTheBackup() {
        val sync = DeviceSync(SyncState.SignedOut)
        show(sync) { SignInScreen(Route.SyncSignIn("juan")) }
        compose.onNodeWithTag(TestTags.SYNC_PASSPHRASE).performTextInput(PASSPHRASE)
        compose.onNodeWithTag(TestTags.SYNC_SUBMIT).performClick()

        waitFor(TestTags.SYNC_REPLACE_DIALOG)
        compose.onNodeWithTag(TestTags.SYNC_DIALOG_CONFIRM).performClick()

        waitFor(TestTags.SYNC_DONE)
        assertEquals(listOf(SignInConfirmations(), SignInConfirmations(replaceLocalData = true)), sync.confirmations)
    }

    @Test
    fun removingALostDeviceAsksForThePassphraseThenRotatesAndShowsTheNewKey() {
        val sync = DeviceSync(SyncState.SignedIn)
        show(sync) { SyncScreen() }
        waitFor(TestTags.SYNC_DEVICE_REMOVE_PREFIX + "lost-phone")
        assertFalse(secure())
        compose.onNodeWithTag(TestTags.SYNC_DEVICE_REMOVE_PREFIX + "lost-phone").performClick()
        compose.onNodeWithTag(TestTags.SYNC_REASON_PREFIX + "lostorstolen").performClick()
        compose.onNodeWithTag(TestTags.SYNC_DIALOG_PASSPHRASE).performTextInput(PASSPHRASE)
        compose.onNodeWithTag(TestTags.SYNC_DIALOG_CONFIRM).performClick()

        waitFor(TestTags.SYNC_KEY_GROUPS)
        assertTrue(secure())
        assertEquals(listOf("revoke:lost-phone", "rotate"), sync.calls)
    }
}
