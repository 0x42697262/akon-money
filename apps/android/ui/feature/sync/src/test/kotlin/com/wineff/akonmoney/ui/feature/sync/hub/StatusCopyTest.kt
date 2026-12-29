package com.wineff.akonmoney.ui.feature.sync.hub

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.sync.BackgroundCheck
import com.wineff.akonmoney.domain.sync.SyncSchedule
import com.wineff.akonmoney.domain.sync.UploadAfterEdit
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.status
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-notnight-xhdpi")
class StatusCopyTest {
    @get:Rule
    val composeRule = createComposeRule()

    private var schedule by mutableStateOf(SyncSchedule())
    private var unpushed by mutableStateOf(0L)

    private fun show() {
        composeRule.setContent {
            AkonTheme {
                SyncContent(
                    SyncHubState(
                        LoadState.Content,
                        status(unpushed = unpushed),
                        devices = DevicesUi.Hidden,
                        schedule = schedule,
                    ),
                    TextFieldState(),
                    TextFieldState(),
                    TextFieldState(),
                    null,
                    SyncActions(),
                )
            }
        }
    }

    private fun expect(text: String) {
        composeRule.onNodeWithText(text).assertIsDisplayed()
        composeRule.onNodeWithText(CLAIM, substring = true).assertDoesNotExist()
    }

    @Test
    fun `up to date names the background check and the upload after an edit`() {
        show()
        val expected =
            mapOf(
                SyncSchedule() to "Checks every hour · uploads 10 seconds after an edit.",
                SyncSchedule(
                    backgroundCheck = BackgroundCheck.FifteenMinutes,
                    uploadAfterEdit = UploadAfterEdit.RightAway,
                ) to "Checks every 15 minutes · uploads right after an edit.",
                SyncSchedule(
                    backgroundCheck = BackgroundCheck.Daily,
                    uploadAfterEdit = UploadAfterEdit.AfterOneMinute,
                ) to "Checks once a day · uploads 1 minute after an edit.",
                SyncSchedule(
                    backgroundCheck = BackgroundCheck.SixHours,
                    uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow,
                ) to "Checks every 6 hours · edits upload with the next check.",
                SyncSchedule(backgroundCheck = BackgroundCheck.Off) to
                    "No background checks · uploads 10 seconds after an edit.",
            )
        expected.forEach { (value, text) ->
            schedule = value
            expect(text)
        }
    }

    @Test
    fun `up to date with nothing automatic says what starts a sync`() {
        show()
        schedule = SyncSchedule(backgroundCheck = BackgroundCheck.Off, uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow)
        expect("Syncs when the app opens and when you tap Sync now.")
        schedule = schedule.copy(syncOnOpen = false)
        expect("Sync runs when you tap Sync now.")
    }

    @Test
    fun `waiting changes name the conditions they wait for`() {
        unpushed = 2
        show()
        val expected =
            mapOf(
                SyncSchedule() to "They sync on their own when you’re online.",
                SyncSchedule(mobileData = false) to "They sync on their own on Wi-Fi.",
                SyncSchedule(onlyWhileCharging = true) to "They sync on their own when you’re online and charging.",
                SyncSchedule(mobileData = false, onlyWhileCharging = true) to
                    "They sync on their own on Wi-Fi while charging.",
                SyncSchedule(backgroundCheck = BackgroundCheck.Off) to "They sync on their own when you’re online.",
            )
        expected.forEach { (value, text) ->
            schedule = value
            composeRule.onNodeWithText(text).assertIsDisplayed()
        }
    }

    @Test
    fun `waiting changes with uploads only on Sync now go with the next check`() {
        unpushed = 2
        show()
        listOf(BackgroundCheck.Hourly, BackgroundCheck.Daily).forEach { check ->
            schedule = SyncSchedule(backgroundCheck = check, uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow)
            expect("They sync with the next check or when you tap Sync now.")
        }
    }

    @Test
    fun `waiting changes with nothing automatic say what sends them`() {
        unpushed = 2
        show()
        schedule = SyncSchedule(backgroundCheck = BackgroundCheck.Off, uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow)
        expect("They sync when you open the app or tap Sync now.")
        schedule = schedule.copy(syncOnOpen = false)
        expect("They sync when you tap Sync now.")
    }

    private companion object {
        const val CLAIM = "on their own"
    }
}
