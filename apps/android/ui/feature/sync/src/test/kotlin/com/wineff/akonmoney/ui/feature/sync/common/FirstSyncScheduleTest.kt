package com.wineff.akonmoney.ui.feature.sync.common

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
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.sync.FakeSync
import com.wineff.akonmoney.ui.feature.sync.status
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertIs

class FirstSyncScheduleTest {
    @Test
    fun `a finished first sync carries the saved schedule`() = runTest {
        val chosen = SyncSchedule(backgroundCheck = BackgroundCheck.Off, mobileData = false)
        val fake = FakeSync(status()).apply { scheduleFlow.value = chosen }
        val done = fake.firstSync(FirstSync.Running(FirstSyncDirection.Upload, Arrival.Created))
        assertEquals(chosen, assertIs<FirstSync.Done>(done).schedule)
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h2400dp-notnight-xhdpi")
class FirstSyncDoneCopyTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `the done page says how changes sync from now on`() {
        var schedule by mutableStateOf(SyncSchedule())
        composeRule.setContent {
            AkonTheme {
                FirstSyncPage(
                    FirstSync.Done(FirstSyncDirection.Upload, Arrival.Created, 0, 2, schedule),
                    onRetry = {},
                    onDone = {},
                )
            }
        }
        val manual =
            SyncSchedule(backgroundCheck = BackgroundCheck.Off, uploadAfterEdit = UploadAfterEdit.OnlyOnSyncNow)
        val expected =
            mapOf(
                SyncSchedule() to "Changes now sync on their own.",
                SyncSchedule(mobileData = false) to "Changes now sync on their own. Automatic syncs wait for Wi-Fi.",
                manual to "Changes sync when the app opens and when you tap Sync now.",
                manual.copy(onlyWhileCharging = true) to
                    "Changes sync when the app opens and when you tap Sync now. " +
                    "Automatic syncs wait until the phone is charging.",
                manual.copy(syncOnOpen = false, mobileData = false) to "Changes sync when you tap Sync now.",
            )
        expected.forEach { (value, text) ->
            schedule = value
            composeRule.onNodeWithText(text).assertIsDisplayed()
        }
    }
}
