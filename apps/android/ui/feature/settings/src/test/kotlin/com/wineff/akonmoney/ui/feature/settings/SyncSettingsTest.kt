package com.wineff.akonmoney.ui.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.RecoveryKeyNotice
import com.wineff.akonmoney.domain.sync.SyncRepository
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.SyncState
import com.wineff.akonmoney.domain.sync.SyncStatus
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlin.test.assertEquals

private const val SAVE_REFUSED = "save refused"

class FakeScheduleSync(private val configured: Boolean = true, state: SyncState = SyncState.SignedIn) {
    val status = MutableStateFlow(SyncStatus(state, 0, 1, 0, RecoveryKeyNotice.None, "juan", 0))
    val schedule = MutableStateFlow(SyncSchedule())
    val saved = mutableListOf<SyncSchedule>()
    var statusFails = false

    val repository: SyncRepository =
        Proxy.newProxyInstance(SyncRepository::class.java.classLoader, arrayOf(SyncRepository::class.java)) {
                _,
                method,
                args,
            ->
            val values = args.orEmpty().filterNot { it is Continuation<*> }
            when (method.name) {
                "getConfigured" -> configured

                "status" -> if (statusFails) flow<SyncStatus> { throw DomainError.Storage(SAVE_REFUSED) } else status

                "schedule" -> schedule

                "setSchedule" -> {
                    val chosen = values[0] as SyncSchedule
                    saved += chosen
                    schedule.value = chosen
                    Unit
                }

                "hashCode" -> 0

                "toString" -> "ScheduleSync"

                else -> error("not used: " + method.name)
            }
        } as SyncRepository
}

class SyncSettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel(sync: SyncRepository?) =
        SettingsViewModel(FakePreferencesRepository(), FakeCurrencyRepository(), FakeTagRepository(), sync = sync)

    @Test
    fun `without a sync server the sync group is hidden`() = runTest(dispatcher) {
        val none = viewModel(null)
        val unconfigured = viewModel(FakeScheduleSync(configured = false, state = SyncState.NotConfigured).repository)
        backgroundScope.launch { none.state.collect {} }
        backgroundScope.launch { unconfigured.state.collect {} }
        advanceUntilIdle()
        assertEquals(SyncSettings.Hidden, none.state.value.sync)
        assertEquals(SyncSettings.Hidden, unconfigured.state.value.sync)
    }

    @Test
    fun `signed out, the sync group only leads to the account`() = runTest(dispatcher) {
        val sync = FakeScheduleSync(state = SyncState.SignedOut)
        val model = viewModel(sync.repository)
        backgroundScope.launch { model.state.collect {} }
        advanceUntilIdle()
        assertEquals(SyncSettings.SignedOut, model.state.value.sync)
        sync.status.value = sync.status.value.copy(state = SyncState.IdentityUnknown)
        advanceUntilIdle()
        assertEquals(SyncSettings.SignedOut, model.state.value.sync)
    }

    @Test
    fun `signed in, the sync group shows the saved schedule and follows it`() = runTest(dispatcher) {
        val sync = FakeScheduleSync()
        val model = viewModel(sync.repository)
        backgroundScope.launch { model.state.collect {} }
        advanceUntilIdle()
        assertEquals(SyncSettings.Active(SyncSchedule()), model.state.value.sync)
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.Daily, mobileData = false)
        sync.schedule.value = chosen
        sync.status.value = sync.status.value.copy(state = SyncState.Resuming)
        advanceUntilIdle()
        assertEquals(SyncSettings.Active(chosen), model.state.value.sync)
    }

    @Test
    fun `choosing a schedule saves it`() = runTest(dispatcher) {
        val sync = FakeScheduleSync()
        val model = viewModel(sync.repository)
        val chosen = SyncSchedule(uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow, onlyWhileCharging = true)
        model.setSyncSchedule(chosen)
        advanceUntilIdle()
        assertEquals(listOf(chosen), sync.saved)
    }

    @Test
    fun `a refused schedule save reports a save failure`() = runTest(dispatcher) {
        val sync = FakeScheduleSync()
        val refusing =
            object : SyncRepository by sync.repository {
                override suspend fun setSchedule(schedule: SyncSchedule): Unit = throw DomainError.Storage(SAVE_REFUSED)
            }
        val model = viewModel(refusing)
        model.events.test {
            model.setSyncSchedule(SyncSchedule(syncOnOpen = false))
            advanceUntilIdle()
            assertEquals(SettingsEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
    }

    @Test
    fun `a sync status that fails to load hides the group and keeps the settings`() = runTest(dispatcher) {
        val sync = FakeScheduleSync().apply { statusFails = true }
        val model = viewModel(sync.repository)
        backgroundScope.launch { model.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Content, model.state.value.load)
        assertEquals(SyncSettings.Hidden, model.state.value.sync)
    }
}

private fun withSync(sync: SyncSettings) =
    SettingsState(load = LoadState.Content, preferences = Preferences(), mainCurrency = PHP, sync = sync)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h4000dp-notnight-xhdpi")
class SyncSettingsUiTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(state: SettingsState, actions: SettingsActions, route: Route = Route.SettingsGeneral) {
        composeRule.setContent {
            AkonTheme(themeMode = ThemeMode.Light) { SettingsRouteContent(route, state, actions) }
        }
    }

    @Test
    fun `the general page's sync group shows the five settings with their values`() {
        show(withSync(SyncSettings.Active(SyncSchedule())), SettingsActions())
        composeRule.onNodeWithText("Sync when the app opens").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Background check").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Every hour").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Upload after an edit").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("After 10 seconds").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Use mobile data").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Only while charging").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `each setting saves a new schedule with only that choice changed`() {
        val saved = mutableListOf<SyncSchedule>()
        show(withSync(SyncSettings.Active(SyncSchedule())), SettingsActions(onSyncSchedule = { saved += it }))
        composeRule.onNodeWithText("Use mobile data").performScrollTo().performClick()
        composeRule.onNodeWithText("Only while charging").performScrollTo().performClick()
        composeRule.onNodeWithText("Sync when the app opens").performScrollTo().performClick()
        composeRule.onNodeWithText("Background check").performScrollTo().performClick()
        composeRule.onNodeWithText("Every 6 hours").performClick()
        composeRule.onNodeWithText("Upload after an edit").performScrollTo().performClick()
        composeRule.onNodeWithText("Only on Sync now").performClick()
        assertEquals(
            listOf(
                SyncSchedule(mobileData = false),
                SyncSchedule(onlyWhileCharging = true),
                SyncSchedule(syncOnOpen = false),
                SyncSchedule(backgroundCheck = BackgroundCheck.SixHours),
                SyncSchedule(uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow),
            ),
            saved,
        )
    }

    @Test
    fun `signed out, the group is one row that opens sync and account`() {
        var opened = 0
        show(withSync(SyncSettings.SignedOut), SettingsActions(onSyncAccount = { opened++ }))
        composeRule.onNodeWithTag(TestTags.SETTINGS_SYNC_ACCOUNT).performScrollTo().performClick()
        assertEquals(1, opened)
        composeRule.onNodeWithText("Background check").assertDoesNotExist()
    }

    @Test
    fun `without a sync server there is no sync group`() {
        show(withSync(SyncSettings.Hidden), SettingsActions())
        composeRule.onNodeWithText("Reports").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Background check").assertDoesNotExist()
        composeRule.onNodeWithTag(TestTags.SETTINGS_SYNC_ACCOUNT).assertDoesNotExist()
    }

    @Test
    fun `the sync settings page holds the same settings`() {
        show(
            withSync(SyncSettings.Active(SyncSchedule(backgroundCheck = BackgroundCheck.Off))),
            SettingsActions(),
            Route.SettingsSync,
        )
        composeRule.onNodeWithTag(TestTags.SETTINGS_SYNC_PAGE).assertIsDisplayed()
        composeRule.onNodeWithText("Background check").assertIsDisplayed()
        composeRule.onNodeWithText("Off").assertIsDisplayed()
    }
}

private val CUSTOM =
    SyncSchedule(
        backgroundCheck = BackgroundCheck.SixHours,
        uploadAfterEdit = UploadAfterEdit.AfterOneMinute,
        mobileData = false,
        onlyWhileCharging = true,
    )

@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SyncSettingsScreens(private val suffix: String, private val theme: ThemeMode) {
    private fun capture(name: String, content: @Composable () -> Unit) =
        captureRoboImage("src/test/screenshots/sync-settings-$name$suffix.png") {
            AkonTheme(themeMode = theme) { content() }
        }

    @Test
    fun page() = capture("page") {
        SettingsRouteContent(Route.SettingsSync, withSync(SyncSettings.Active(CUSTOM)), SettingsActions())
    }

    @Test
    fun pageDefaults() = capture("page-defaults") {
        SettingsRouteContent(Route.SettingsSync, withSync(SyncSettings.Active(SyncSchedule())), SettingsActions())
    }

    @Test
    fun signedOut() = capture("signed-out") {
        SettingsRouteContent(Route.SettingsSync, withSync(SyncSettings.SignedOut), SettingsActions())
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-notnight-xhdpi")
class SyncSettingsLightScreenshotTest : SyncSettingsScreens("-light", ThemeMode.Light)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-night-hdpi", fontScale = 2f)
class SyncSettingsLargeTextScreenshotTest : SyncSettingsScreens("-font-200", ThemeMode.Dark)

@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class SyncSettingsGeneralScreens(private val suffix: String, private val theme: ThemeMode) {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun general() {
        composeRule.setContent {
            AkonTheme(themeMode = theme) {
                SettingsRouteContent(
                    Route.SettingsGeneral,
                    withSync(SyncSettings.Active(SyncSchedule())),
                    SettingsActions(),
                )
            }
        }
        composeRule
            .onNode(hasScrollAction())
            .performScrollToNode(hasText(GENERAL_LAST_LINE, substring = true))
        composeRule.onRoot().captureRoboImage("src/test/screenshots/sync-settings-general$suffix.png")
    }

    private companion object {
        const val GENERAL_LAST_LINE = "These settings stay on this phone"
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-notnight-xhdpi")
class SyncSettingsGeneralLightScreenshotTest : SyncSettingsGeneralScreens("-light", ThemeMode.Light)

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h1600dp-night-hdpi", fontScale = 2f)
class SyncSettingsGeneralLargeTextScreenshotTest : SyncSettingsGeneralScreens("-font-200", ThemeMode.Dark)
