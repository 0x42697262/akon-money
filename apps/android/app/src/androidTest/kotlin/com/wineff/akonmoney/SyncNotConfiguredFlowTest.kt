package com.wineff.akonmoney

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TIMEOUT_MILLIS = 15_000L
private const val MORE_TAB = "more"
private const val SYNC_ROW = "sync"

@RunWith(AndroidJUnit4::class)
class SyncNotConfiguredFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun launch() {
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun aBuildWithoutASyncServerSaysSoFromTheMoreRow() {
        compose.waitForTag(TestTags.NAV_PREFIX + MORE_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).performClick()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + SYNC_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + SYNC_ROW).performClick()
        compose.waitForTag(TestTags.SYNC_NOT_CONFIGURED)
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
