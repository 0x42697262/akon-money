package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.SavedStateHandle
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.status
import kotlinx.coroutines.Dispatchers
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
import java.time.ZoneId
import kotlin.test.assertEquals

class ScheduleViewModelTest {
    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `the hub carries the saved schedule and follows changes to it`() = runTest(dispatcher) {
        val fake = FakeSync(status())
        val viewModel = SyncViewModel(SavedStateHandle(), fake, ZoneId.of("Asia/Manila"), dispatcher)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(SyncSchedule(), viewModel.state.value.schedule)
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.Off)
        fake.scheduleFlow.value = chosen
        advanceUntilIdle()
        assertEquals(chosen, viewModel.state.value.schedule)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-notnight-xhdpi")
class ScheduleRowTest {
    @get:Rule
    val composeRule = createComposeRule()

    private fun show(schedule: SyncSchedule, actions: SyncActions = SyncActions()) {
        val state = SyncHubState(LoadState.Content, status(), devices = DevicesUi.Hidden, schedule = schedule)
        composeRule.setContent {
            AkonTheme {
                SyncContent(state, TextFieldState(), TextFieldState(), TextFieldState(), null, actions)
            }
        }
    }

    @Test
    fun `the account page states the default schedule in plain words`() {
        show(SyncSchedule())
        composeRule.onNodeWithTag(TestTags.SYNC_SCHEDULE).performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Checks every hour").assertIsDisplayed()
    }

    @Test
    fun `each limit the schedule sets is named`() {
        show(
            SyncSchedule(
                syncOnOpen = false,
                backgroundCheck = BackgroundCheck.SixHours,
                uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow,
                mobileData = false,
                onlyWhileCharging = true,
            ),
        )
        composeRule
            .onNodeWithText(
                "Checks every 6 hours · Wi-Fi only · While charging · Not when the app opens · Edits wait for Sync now",
            ).performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `every background check reads as its own sentence`() {
        val expected =
            mapOf(
                BackgroundCheck.FifteenMinutes to "Checks every 15 minutes",
                BackgroundCheck.Hourly to "Checks every hour",
                BackgroundCheck.SixHours to "Checks every 6 hours",
                BackgroundCheck.TwelveHours to "Checks every 12 hours",
                BackgroundCheck.Daily to "Checks once a day",
                BackgroundCheck.Off to "No background checks",
            )
        assertEquals(BackgroundCheck.entries.toSet(), expected.keys)
        var check by mutableStateOf(BackgroundCheck.FifteenMinutes)
        composeRule.setContent {
            AkonTheme {
                SyncContent(
                    SyncHubState(
                        LoadState.Content,
                        status(),
                        devices = DevicesUi.Hidden,
                        schedule = SyncSchedule(backgroundCheck = check),
                    ),
                    TextFieldState(),
                    TextFieldState(),
                    TextFieldState(),
                    null,
                    SyncActions(),
                )
            }
        }
        expected.forEach { (value, text) ->
            check = value
            composeRule.onNodeWithText(text).performScrollTo().assertIsDisplayed()
        }
    }

    @Test
    fun `the schedule row opens the sync settings`() {
        var opened = 0
        show(SyncSchedule(), SyncActions(onSchedule = { opened++ }))
        composeRule.onNodeWithTag(TestTags.SYNC_SCHEDULE).performScrollTo().performClick()
        assertEquals(1, opened)
    }
}
