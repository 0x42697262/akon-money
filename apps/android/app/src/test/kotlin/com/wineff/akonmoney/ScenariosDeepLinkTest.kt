package com.wineff.akonmoney

import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import com.wineff.akonmoney.ui.feature.settings.R as SettingsR

private const val MORE_TAB = "more"
private const val SETTINGS_ROW = "settings"
private const val GENERAL_ROW = "general"
private const val TIMEOUT_MILLIS = 5_000L

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class ScenariosDeepLinkTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var controller: ActivityController<MainActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    @Test
    fun settingsGeneralScenariosOpensTheReportWithAdjustOpen() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
        compose.waitForTag(TestTags.NAV_PREFIX + MORE_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).performClick()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + SETTINGS_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + SETTINGS_ROW).performClick()
        compose.waitForTag(TestTags.SETTINGS_ROW_PREFIX + GENERAL_ROW)
        compose.onNodeWithTag(TestTags.SETTINGS_ROW_PREFIX + GENERAL_ROW).performClick()
        val scenarios = string(SettingsR.string.settings_scenarios)
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodes(hasScrollAction()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(hasScrollAction()).performScrollToNode(hasText(scenarios))
        compose.onNodeWithText(scenarios).performClick()

        compose.waitForTag(TestTags.SCENARIOS_ADJUST_DONE)
    }

    private fun string(id: Int): String = ApplicationProvider.getApplicationContext<TestApplication>().getString(id)

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
