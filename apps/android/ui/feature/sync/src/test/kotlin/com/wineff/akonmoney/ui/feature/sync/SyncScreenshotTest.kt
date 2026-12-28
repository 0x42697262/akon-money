package com.wineff.akonmoney.ui.feature.sync

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.ExperimentalRoborazziApi
import com.github.takahirom.roborazzi.captureScreenRoboImage
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.error.SyncEntityKind
import com.wineff.akonmoney.domain.error.SyncTamperCheck
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.OversizedValue
import com.wineff.akonmoney.domain.sync.PassphraseAssessment
import com.wineff.akonmoney.domain.sync.PassphraseStrength
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SettingScreen
import com.wineff.akonmoney.domain.sync.SyncActivity
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.sync.common.Arrival
import com.wineff.akonmoney.ui.feature.sync.common.FirstSync
import com.wineff.akonmoney.ui.feature.sync.common.FirstSyncDirection
import com.wineff.akonmoney.ui.feature.sync.common.KeyStep
import com.wineff.akonmoney.ui.feature.sync.common.MeterUi
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKey
import com.wineff.akonmoney.ui.feature.sync.common.RecoveryKeyUi
import com.wineff.akonmoney.ui.feature.sync.create.CreateAccountContent
import com.wineff.akonmoney.ui.feature.sync.create.CreateActions
import com.wineff.akonmoney.ui.feature.sync.create.CreateFields
import com.wineff.akonmoney.ui.feature.sync.create.CreateStage
import com.wineff.akonmoney.ui.feature.sync.create.CreateState
import com.wineff.akonmoney.ui.feature.sync.create.OversizedDialog
import com.wineff.akonmoney.ui.feature.sync.hub.DeviceRow
import com.wineff.akonmoney.ui.feature.sync.hub.DevicesUi
import com.wineff.akonmoney.ui.feature.sync.hub.HubTask
import com.wineff.akonmoney.ui.feature.sync.hub.RemoveReason
import com.wineff.akonmoney.ui.feature.sync.hub.SyncActions
import com.wineff.akonmoney.ui.feature.sync.hub.SyncContent
import com.wineff.akonmoney.ui.feature.sync.hub.SyncDialog
import com.wineff.akonmoney.ui.feature.sync.hub.SyncHubState
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseActions
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseContent
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseFields
import com.wineff.akonmoney.ui.feature.sync.passphrase.ChangePassphraseState
import com.wineff.akonmoney.ui.feature.sync.passphrase.PassphraseField
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverActions
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverContent
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverFields
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverStage
import com.wineff.akonmoney.ui.feature.sync.recover.RecoverState
import com.wineff.akonmoney.ui.feature.sync.reset.ResetActions
import com.wineff.akonmoney.ui.feature.sync.reset.ResetFields
import com.wineff.akonmoney.ui.feature.sync.reset.ResetMethod
import com.wineff.akonmoney.ui.feature.sync.reset.ResetServerContent
import com.wineff.akonmoney.ui.feature.sync.reset.ResetStage
import com.wineff.akonmoney.ui.feature.sync.reset.ResetState
import com.wineff.akonmoney.ui.feature.sync.signin.SignInActions
import com.wineff.akonmoney.ui.feature.sync.signin.SignInContent
import com.wineff.akonmoney.ui.feature.sync.signin.SignInDialog
import com.wineff.akonmoney.ui.feature.sync.signin.SignInStage
import com.wineff.akonmoney.ui.feature.sync.signin.SignInState
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate

private val STRONG = MeterUi(30, PassphraseAssessment(null, PassphraseStrength.Strong, 16.2, 1.6e10))
private val FAIR = MeterUi(16, PassphraseAssessment(null, PassphraseStrength.Fair, 11.4, 2.5e5))
private val COMMON =
    MeterUi(14, PassphraseAssessment(ErrorCode.SyncPassphraseBlocklisted, PassphraseStrength.Weak, 3.0, 0.0))
private val SHORT =
    MeterUi(7, PassphraseAssessment(ErrorCode.SyncPassphraseTooShort(12), PassphraseStrength.Weak, 4.0, 0.0))
private val DEVICES =
    DevicesUi.Loaded(
        listOf(
            DeviceRow("a", true, LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-15")),
            DeviceRow("b", false, LocalDate.parse("2026-10-02"), LocalDate.parse("2026-11-14")),
            DeviceRow("c", false, LocalDate.parse("2026-06-20"), null),
        ),
    )
private const val INVITE = "ABCDE-FGHJK-MNPQR-STVWX"
private const val KEY_WITH_TYPO = "ABCDE-FGHJK-MNPQR-STVWX-YZ012-34567-89ABC-DEFGH-JKMNP-QRSTV-WXY0Q"

private val OVERSIZED =
    listOf(
        OversizedValue(SyncEntityKind.Setting, "akon-money:metrics:impulse-cats:v1", removable = true),
        OversizedValue(SyncEntityKind.Setting, "akon-money.categories", screen = SettingScreen.Tags),
        OversizedValue(SyncEntityKind.Setting, "akon-money:metrics:unknown:v9"),
        OversizedValue(SyncEntityKind.Expense, null),
    )
private val ACCOUNT =
    SyncHubState(load = LoadState.Content, status = status(), devices = DEVICES, schedule = SyncSchedule())

private fun key(step: KeyStep = KeyStep.Show, error: ErrorCode? = null, leaving: Boolean = false) =
    RecoveryKeyUi(RecoveryKey(KEY.toCharArray()), step, error, leaving = leaving)

@Composable
private fun field(text: String = "") = remember { TextFieldState(text) }

@OptIn(ExperimentalRoborazziApi::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SyncScreens(private val suffix: String, private val theme: ThemeMode) {
    @get:Rule
    val composeRule = createComposeRule()

    private fun capture(
        name: String,
        spinning: Boolean = false,
        scrollTo: String? = null,
        content: @Composable () -> Unit,
    ) {
        composeRule.mainClock.autoAdvance = !spinning
        composeRule.setContent { AkonTheme(themeMode = theme) { content() } }
        composeRule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        scrollTo?.let { tag ->
            composeRule.onNodeWithTag(TestTags.SYNC_ACCOUNT).performScrollToNode(hasTestTag(tag))
            composeRule.mainClock.advanceTimeBy(SETTLE_MILLIS)
        }
        captureScreenRoboImage("src/test/screenshots/sync-$name$suffix.png")
    }

    private fun captureStill(name: String, content: @Composable () -> Unit) =
        capture(name, spinning = true, content = content)

    @Composable
    private fun Hub(state: SyncHubState, passphrase: String = "", deleteWord: String = "") =
        SyncContent(state, field(passphrase), field(deleteWord), field(), SERVER, SyncActions())

    @Test
    fun notConfigured() = capture("not-configured") {
        Hub(SyncHubState(LoadState.Content, status(SyncState.NotConfigured)))
    }

    @Test
    fun intro() = capture("intro") { Hub(SyncHubState(LoadState.Content, status(SyncState.SignedOut))) }

    @Test
    fun identityUnknown() =
        capture("identity-unknown") { Hub(SyncHubState(LoadState.Content, status(SyncState.IdentityUnknown))) }

    @Test
    fun signOutUnfinished() =
        capture("sign-out-unfinished") { Hub(SyncHubState(LoadState.Content, status(SyncState.SignOutUnfinished))) }

    @Test
    fun accountDeleted() = capture("account-deleted") {
        Hub(SyncHubState(LoadState.Content, status(stoppedBy = ErrorCode.SyncAccountDeleted)))
    }

    @Test
    fun account() = capture("account") { Hub(ACCOUNT.copy(activity = SyncActivity.Done(12, 3))) }

    @Test
    fun accountSchedule() = capture("account-schedule", scrollTo = TestTags.SYNC_SCHEDULE) {
        Hub(
            ACCOUNT.copy(
                schedule =
                SyncSchedule(
                    backgroundCheck = BackgroundCheck.SixHours,
                    mobileData = false,
                    onlyWhileCharging = true,
                ),
            ),
        )
    }

    @Test
    fun accountWaiting() =
        capture("account-waiting") { Hub(ACCOUNT.copy(status = status(unpushed = 3, pendingRebase = 2))) }

    @Test
    fun accountFailed() = capture("account-failed") {
        Hub(
            ACCOUNT.copy(status = status(unpushed = 3), activity = SyncActivity.Failed(ErrorCode.SyncNetworkFailed)),
        )
    }

    @Test
    fun accountClockPoisoned() = capture("account-clock-poisoned") {
        Hub(ACCOUNT.copy(activity = SyncActivity.Failed(ErrorCode.SyncClockPoisoned)))
    }

    @Test
    fun accountPaused() = capture("account-paused") {
        Hub(ACCOUNT.copy(status = status(stoppedBy = ErrorCode.SyncDeviceRevoked), devices = DevicesUi.Hidden))
    }

    @Test
    fun accountRollback() = capture("account-rollback") {
        Hub(
            ACCOUNT.copy(
                status = status(stoppedBy = ErrorCode.SyncTamperSuspected(SyncTamperCheck.Rollback)),
                devices = DevicesUi.Hidden,
            ),
        )
    }

    @Test
    fun accountBanners() = capture("account-banners") {
        Hub(
            ACCOUNT.copy(
                status = status(notice = RecoveryKeyNotice.NeverConfirmed),
                rotationOwed = true,
                devices = DevicesUi.Failed(ErrorCode.SyncNetworkFailed),
            ),
        )
    }

    @Test
    fun accountSyncing() = captureStill("account-syncing") { Hub(ACCOUNT.copy(activity = SyncActivity.Running)) }

    @Test
    fun removeDevice() = capture("remove-device") {
        Hub(ACCOUNT.copy(dialog = SyncDialog.RemoveDevice("b", RemoveReason.LostOrStolen)), GOOD_PASSPHRASE)
    }

    @Test
    fun removeDeviceFailed() = capture("remove-device-wrong-passphrase") {
        Hub(
            ACCOUNT.copy(dialog = SyncDialog.RemoveDevice("b"), dialogError = ErrorCode.SyncLoginFailed),
            GOOD_PASSPHRASE,
        )
    }

    @Test
    fun replaceKey() = capture("replace-key") { Hub(ACCOUNT.copy(dialog = SyncDialog.ReplaceKey)) }

    @Test
    fun rotateKeys() = capture("rotate-keys") { Hub(ACCOUNT.copy(dialog = SyncDialog.RotateKeys, rotationOwed = true)) }

    @Test
    fun rotatingKeys() = captureStill("rotating-keys") {
        Hub(ACCOUNT.copy(dialog = SyncDialog.RotateKeys, task = HubTask.RotatingKeys), GOOD_PASSPHRASE)
    }

    @Test
    fun signOut() = capture("sign-out") {
        Hub(ACCOUNT.copy(status = status(unpushed = 3), dialog = SyncDialog.SignOut(discard = true)))
    }

    @Test
    fun deleteAccount() =
        capture("delete-account") { Hub(ACCOUNT.copy(dialog = SyncDialog.DeleteAccount), deleteWord = "DELETE") }

    @Test
    fun privacy() = capture("privacy") { Hub(ACCOUNT.copy(dialog = SyncDialog.Privacy)) }

    @Test
    fun recoveryKey() = capture("key") { Hub(ACCOUNT.copy(key = key())) }

    @Test
    fun recoveryKeyConfirm() = capture("key-confirm-wrong") {
        SyncContent(
            ACCOUNT.copy(key = key(KeyStep.Confirm, ErrorCode.SyncRecoveryKeyLastGroupWrong)),
            field(),
            field(),
            field("AAAAA"),
            SERVER,
            SyncActions(),
        )
    }

    @Test
    fun recoveryKeyLeave() = capture("key-leave") { Hub(ACCOUNT.copy(key = key(leaving = true))) }

    @Composable
    private fun Create(
        state: CreateState,
        passphrase: String = GOOD_PASSPHRASE,
        confirmation: String = GOOD_PASSPHRASE,
        invite: String = "",
    ) = CreateAccountContent(
        state,
        CreateFields(field(passphrase), field(confirmation), field(), field(invite)),
        SERVER,
        CreateActions(),
    )

    @Test
    fun createEmpty() = capture("create-empty") { Create(CreateState(), "", "") }

    @Test
    fun createStrong() = capture("create-strong") { Create(CreateState("juan", meter = STRONG, canCreate = true)) }

    @Test
    fun createFair() = capture("create-fair") { Create(CreateState("juan", meter = FAIR, canCreate = true)) }

    @Test
    fun createCommon() = capture("create-common") { Create(CreateState("juan", meter = COMMON), WEAK_PASSPHRASE, "") }

    @Test
    fun createShortMismatch() = capture("create-short-mismatch") {
        Create(CreateState("juan", meter = SHORT, mismatch = true), "lantern", "lanterns")
    }

    @Test
    fun createAlreadyRegistered() = capture("create-already-registered") {
        Create(
            CreateState("juan", CreateStage.Form(error = ErrorCode.SyncAlreadyRegistered), STRONG, canCreate = true),
        )
    }

    @Test
    fun createInvite() = capture("create-invite") {
        Create(CreateState("juan", meter = STRONG, canCreate = true), invite = INVITE)
    }

    @Test
    fun createInviteInvalid() = capture("create-invite-invalid") {
        Create(
            CreateState("juan", CreateStage.Form(error = ErrorCode.SyncInviteInvalid), STRONG, canCreate = true),
            invite = INVITE,
        )
    }

    @Test
    fun createRegistrationClosed() = capture("create-registration-closed") {
        Create(
            CreateState("juan", CreateStage.Form(error = ErrorCode.SyncRegistrationClosed), STRONG, canCreate = true),
        )
    }

    @Test
    fun createBusy() =
        captureStill("create-busy") { Create(CreateState("juan", CreateStage.Form(busy = true), STRONG)) }

    @Test
    fun createOversized() = capture("create-oversized") {
        Create(
            CreateState(
                "juan",
                CreateStage.Form(error = ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting)),
                STRONG,
                oversized =
                OversizedDialog(
                    OVERSIZED,
                ),
            ),
        )
    }

    @Test
    fun createRemoveConfirm() = capture("create-remove-setting") {
        Create(
            CreateState(
                "juan",
                CreateStage.Form(error = ErrorCode.SyncValueTooLarge(SyncEntityKind.Setting)),
                STRONG,
                oversized = OversizedDialog(OVERSIZED, confirming = "akon-money:metrics:impulse-cats:v1"),
            ),
        )
    }

    @Test
    fun keyLost() = capture("key-lost") { Create(CreateState("juan", CreateStage.KeyLost())) }

    @Test
    fun firstSyncRunning() = captureStill("first-sync-upload") {
        Create(
            CreateState("juan", CreateStage.Syncing(FirstSync.Running(FirstSyncDirection.Upload, Arrival.Created))),
        )
    }

    @Test
    fun firstSyncDone() = capture("first-sync-done") {
        Create(
            CreateState(
                "juan",
                CreateStage.Syncing(FirstSync.Done(FirstSyncDirection.Upload, Arrival.Created, 0, 2_169)),
            ),
        )
    }

    @Test
    fun firstSyncFailed() = capture("first-sync-failed") {
        Create(
            CreateState(
                "juan",
                CreateStage.Syncing(
                    FirstSync.Failed(FirstSyncDirection.Upload, Arrival.Created, ErrorCode.SyncNetworkFailed),
                ),
            ),
        )
    }

    @Composable
    private fun SignIn(state: SignInState) =
        SignInContent(state, field(GOOD_PASSPHRASE), field(), SERVER, SignInActions())

    @Test
    fun signIn() = capture("sign-in") { SignIn(SignInState("juan", canSignIn = true)) }

    @Test
    fun signInFailed() = capture("sign-in-wrong-passphrase") {
        SignIn(SignInState("juan", SignInStage.Form(error = ErrorCode.SyncLoginFailed), canSignIn = true))
    }

    @Test
    fun signInDeviceLimit() = capture("sign-in-device-limit") {
        SignIn(
            SignInState("juan", SignInStage.Form(error = ErrorCode.SyncDeviceLimitReached(10)), canSignIn = true),
        )
    }

    @Test
    fun signInDownloading() = captureStill("sign-in-downloading") {
        SignIn(SignInState("juan", SignInStage.Downloading))
    }

    @Test
    fun signInReplace() = capture("sign-in-replace") {
        SignIn(
            SignInState(
                "juan",
                SignInStage.Form(error = ErrorCode.SyncSignInReplacesData),
                SignInDialog.ReplaceData,
            ),
        )
    }

    @Test
    fun signInEmptyAccount() = capture("sign-in-empty-account") {
        SignIn(
            SignInState(
                "juan",
                SignInStage.Form(error = ErrorCode.SyncAccountEmpty),
                SignInDialog.BecomeAccountData,
            ),
        )
    }

    @Test
    fun signInJoined() = capture("sign-in-joined") {
        SignIn(
            SignInState(
                "juan",
                SignInStage.Syncing(
                    FirstSync.Done(
                        FirstSyncDirection.Download,
                        Arrival.Joined("akon-money-before-sign-in-2026-11-15.db"),
                        2_169,
                        0,
                    ),
                ),
            ),
        )
    }

    @Test
    fun signInRejoined() = capture("sign-in-rejoined") {
        SignIn(
            SignInState(
                "juan",
                SignInStage.Syncing(
                    FirstSync.Done(FirstSyncDirection.Download, Arrival.Rejoined(12, 1, 2), 40, 12),
                ),
            ),
        )
    }

    @Composable
    private fun Recover(state: RecoverState, recoveryKey: String = KEY.lowercase()) = RecoverContent(
        state,
        RecoverFields(field(recoveryKey), field(GOOD_PASSPHRASE), field(GOOD_PASSPHRASE), field()),
        SERVER,
        RecoverActions(),
    )

    @Test
    fun recoverKey() = capture("recover-key") { Recover(RecoverState("juan", canContinue = true)) }

    @Test
    fun recoverTypo() = capture("recover-typo") {
        Recover(RecoverState("juan", RecoverStage.EnterKey(error = ErrorCode.SyncRecoveryKeyTypo)))
    }

    @Test
    fun recoverNewPassphrase() = capture("recover-new-passphrase") {
        Recover(RecoverState("juan", RecoverStage.NewPassphrase(), STRONG, canRecover = true))
    }

    @Test
    fun recoverAfter() = capture("recover-after") { Recover(RecoverState("juan", RecoverStage.AfterRecovery())) }

    @Test
    fun recoverAfterRestored() = capture("recover-after-passphrase") {
        Recover(RecoverState("juan", RecoverStage.AfterRecovery(needsPassphrase = true)))
    }

    @Test
    fun recoverDoneRejoined() = capture("recover-done-rejoined") {
        Recover(
            RecoverState(
                "juan",
                RecoverStage.Syncing(
                    FirstSync.Done(FirstSyncDirection.Download, Arrival.Recovered(Arrival.Rejoined(4, 1, 0)), 40, 4),
                ),
            ),
        )
    }

    @Test
    fun changePassphrase() = capture("change-passphrase") {
        ChangePassphraseContent(
            ChangePassphraseState(meter = STRONG, signOutOthers = true, canSave = true),
            ChangePassphraseFields(field(GOOD_PASSPHRASE), field(GOOD_PASSPHRASE), field(GOOD_PASSPHRASE)),
            ChangePassphraseActions(),
        )
    }

    @Test
    fun changePassphraseWrong() = capture("change-passphrase-wrong") {
        ChangePassphraseContent(
            ChangePassphraseState(
                meter = STRONG,
                error = ErrorCode.SyncLoginFailed,
                errorField = PassphraseField.Current,
            ),
            ChangePassphraseFields(field("wrong"), field(GOOD_PASSPHRASE), field(GOOD_PASSPHRASE)),
            ChangePassphraseActions(),
        )
    }

    @Composable
    private fun Reset(state: ResetState, credential: String = GOOD_PASSPHRASE) = ResetServerContent(
        state,
        ResetFields(field(credential), field(GOOD_PASSPHRASE), field(GOOD_PASSPHRASE), field()),
        "juan",
        SERVER,
        ResetActions(),
    )

    @Test
    fun reset() = capture("reset") { Reset(ResetState(meter = STRONG, canReset = true)) }

    @Test
    fun resetWithKey() = capture("reset-recovery-key") {
        Reset(
            ResetState(ResetMethod.RecoveryKey, ResetStage.Form(error = ErrorCode.SyncRecoveryKeyTypo), STRONG),
            credential = KEY_WITH_TYPO,
        )
    }

    @Test
    fun resetKeep() = capture("reset-keep") { Reset(ResetState(meter = STRONG, confirmKeep = true)) }

    private companion object {
        const val SETTLE_MILLIS = 2_000L
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class SyncScreenshotTest : SyncScreens("", ThemeMode.Dark)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-notnight-xhdpi")
class SyncLightScreenshotTest : SyncScreens("-light", ThemeMode.Light)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2800dp-night-hdpi", fontScale = 2f)
class SyncLargeTextScreenshotTest : SyncScreens("-font-200", ThemeMode.Dark)
