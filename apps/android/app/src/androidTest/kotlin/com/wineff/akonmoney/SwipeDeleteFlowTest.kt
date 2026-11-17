package com.wineff.akonmoney

import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime

private const val TIMEOUT_MILLIS = 10_000L
private const val KEPT_MINOR = 12_300L
private const val DELETED_MINOR = 45_600L
private const val HISTORY_TAB = "history"

@RunWith(AndroidJUnit4::class)
class SwipeDeleteFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @After
    fun close() {
        scenario?.close()
        runBlocking { TestData.container.preferences.setSwipeDelete(SwipeDelete.Left) }
    }

    @Test
    fun swipeLeftDeletesAndSwipeRightDoesNothing() {
        val (kept, deleted) = seed(SwipeDelete.Left)

        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + kept.id).performTouchInput { swipeRight() }
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + deleted.id).performTouchInput { swipeLeft() }

        assertOnlyDeleted(kept, deleted)
    }

    @Test
    fun swipeRightDeletesAndSwipeLeftDoesNothing() {
        val (kept, deleted) = seed(SwipeDelete.Right)

        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + kept.id).performTouchInput { swipeLeft() }
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + deleted.id).performTouchInput { swipeRight() }

        assertOnlyDeleted(kept, deleted)
    }

    private fun seed(swipe: SwipeDelete): Pair<Expense, Expense> {
        TestData.reset()
        val created =
            runBlocking {
                val container = TestData.container
                container.preferences.setSwipeDelete(swipe)
                val now = OffsetDateTime.now()
                val kept = container.expenses.create(
                    ExpenseDraft(DraftAmount.Minor(KEPT_MINOR), "Kept", now, emptyList()),
                )
                val deleted =
                    container.expenses.create(
                        ExpenseDraft(DraftAmount.Minor(DELETED_MINOR), "Deleted", now.minusHours(1), emptyList()),
                    )
                kept to deleted
            }
        scenario = ActivityScenario.launch(MainActivity::class.java)
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitForTag(TestTags.EXPENSE_ROW_PREFIX + created.first.id)
        compose.waitForTag(TestTags.EXPENSE_ROW_PREFIX + created.second.id)
        return created
    }

    private fun assertOnlyDeleted(kept: Expense, deleted: Expense) {
        compose.waitUntil(TIMEOUT_MILLIS) { remainingIds().none { it == deleted.id } }
        assertEquals(listOf(kept.id), remainingIds())
    }

    private fun remainingIds(): List<Long> = runBlocking {
        TestData.container.expenses
            .expenses(ExpenseQuery(pageSize = DomainConstants.MAX_PAGE_SIZE))
            .first()
            .items
            .map { it.id }
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
