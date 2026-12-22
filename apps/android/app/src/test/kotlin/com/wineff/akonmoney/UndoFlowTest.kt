package com.wineff.akonmoney

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import com.wineff.akonmoney.ui.core.R as CoreR

private const val HISTORY_TAB = "history"
private const val TIMEOUT_MILLIS = 5_000L
private const val SETTLE_STEP_MILLIS = 50L
private const val NEWEST_ID = 1L
private const val SECOND_ID = 2L
private const val NEWEST_NOTE = "Row 1"
private const val SECOND_NOTE = "Row 2"

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class UndoFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var controller: ActivityController<MainActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    @Test
    fun historyShowsASwipedRowAgainRightAfterUndo() {
        launch()
        openHistory()
        swipeAway(NEWEST_ID, NEWEST_NOTE)

        undo()

        compose.waitForText(NEWEST_NOTE)
        compose.onNodeWithText(NEWEST_NOTE, useUnmergedTree = true).assertIsDisplayed()
    }

    @Test
    fun historyShowsEveryBulkDeletedRowAgainRightAfterUndo() {
        launch()
        openHistory()
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + NEWEST_ID).performTouchInput { longClick() }
        compose.waitForTag(TestTags.HISTORY_DELETE)
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + SECOND_ID).performClick()
        compose.onNodeWithTag(TestTags.HISTORY_DELETE).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) { gone(NEWEST_NOTE) && gone(SECOND_NOTE) }
        assertTrue(compose.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty())
        val app = ApplicationProvider.getApplicationContext<TestApplication>()
        assertTrue(app.container.expenses.items.value.none { it.id == NEWEST_ID || it.id == SECOND_ID })

        undo()

        listOf(NEWEST_NOTE, SECOND_NOTE).forEach { note ->
            compose.waitForText(note)
            compose.onNodeWithText(note, useUnmergedTree = true).assertIsDisplayed()
        }
    }

    @Test
    fun homeTodayRowsCannotBeSwipedAway() {
        launch()
        val row = TestTags.EXPENSE_ROW_PREFIX + NEWEST_ID
        compose.waitForTag(row)
        compose.onNodeWithTag(row).performTouchInput { swipeLeft() }
        compose.waitForIdle()

        val app = ApplicationProvider.getApplicationContext<TestApplication>()
        assertTrue(app.container.expenses.items.value.any { it.id == NEWEST_ID })
        assertTrue(compose.onAllNodesWithText(string(CoreR.string.action_undo)).fetchSemanticsNodes().isEmpty())
    }

    private fun launch() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
    }

    private fun openHistory() {
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitForTag(TestTags.HISTORY_LIST)
        compose.waitForTag(TestTags.EXPENSE_ROW_PREFIX + NEWEST_ID)
    }

    private fun swipeAway(id: Long, note: String) {
        val row = TestTags.EXPENSE_ROW_PREFIX + id
        settleUntil {
            compose.onAllNodesWithTag(row).fetchSemanticsNodes().any { node ->
                node.boundsInRoot.height > 0f
            }
        }
        compose.onNodeWithTag(row).performTouchInput { swipeLeft() }
        settleUntil { gone(note) }
    }

    private fun undo() {
        val undo = string(CoreR.string.action_undo)
        compose.waitForText(undo)
        compose.onNodeWithText(undo).performClick()
        compose.waitForIdle()
    }

    private fun settleUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met within $TIMEOUT_MILLIS ms" }
            Thread.sleep(SETTLE_STEP_MILLIS)
            compose.waitForIdle()
        }
    }

    private fun gone(note: String) =
        compose.onAllNodesWithText(note, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()

    private fun string(id: Int): String = ApplicationProvider.getApplicationContext<TestApplication>().getString(id)

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }

    private fun ComposeTestRule.waitForText(text: String) = settleUntil {
        onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()
    }
}
