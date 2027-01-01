package com.wineff.akonmoney

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime

private const val TIMEOUT_MILLIS = 10_000L
private const val DINING_OUT = "Dining Out"
private const val SNACKS = "Coffee & Snacks"
private const val TAXI = "Taxi & Ride-hailing"
private const val LUNCH_MINOR = 18_900L
private const val DINNER_MINOR = 25_000L
private const val GRAB_MINOR = 24_500L
private const val HOURS_APART = 2L
private const val HISTORY_TAB = "history"

@RunWith(AndroidJUnit4::class)
class HistoryFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var lunch: Expense
    private lateinit var dinner: Expense
    private lateinit var grab: Expense
    private lateinit var snacks: Tag
    private lateinit var food: Tag

    @Before
    fun seedAndLaunch() {
        TestData.reset()
        runBlocking {
            val container = TestData.container
            val tags = container.tags.tags().first().associateBy { it.name }
            food = tags.getValue(DINING_OUT)
            snacks = tags.getValue(SNACKS)
            val transport = tags.getValue(TAXI)
            val now = OffsetDateTime.now()
            fun draft(minor: Long, note: String, tag: Tag, hoursAgo: Long) =
                ExpenseDraft(DraftAmount.Minor(minor), note, now.minusHours(hoursAgo), listOf(tag.id))
            lunch = container.expenses.create(draft(LUNCH_MINOR, "Lunch", food, HOURS_APART))
            dinner = container.expenses.create(draft(DINNER_MINOR, "Dinner", food, 1))
            grab = container.expenses.create(draft(GRAB_MINOR, "Grab", transport, HOURS_APART * HOURS_APART))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun filteringByATagThenAddingATagToTwoRowsShowsItOnBoth() {
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitForTag(TestTags.HISTORY_FILTER)
        compose.onNodeWithTag(TestTags.HISTORY_FILTER).performClick()
        compose.waitForTag(TestTags.TAG_FIELD_CHOOSE)
        compose.onNodeWithTag(TestTags.TAG_FIELD_CHOOSE).performClick()
        compose.waitForTag(TestTags.TAG_PICKER_ROW_PREFIX + food.id)
        compose.onNodeWithTag(TestTags.TAG_PICKER_ROW_PREFIX + food.id).performClick()
        compose.onNodeWithTag(TestTags.TAG_PICKER_DONE).performClick()
        compose.waitForTag(TestTags.HISTORY_SHOW_RESULTS)
        compose.onNodeWithTag(TestTags.HISTORY_SHOW_RESULTS).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.EXPENSE_ROW_PREFIX + grab.id).fetchSemanticsNodes().isEmpty() &&
                compose.onAllNodesWithTag(TestTags.HISTORY_FILTER_SHEET).fetchSemanticsNodes().isEmpty()
        }

        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + lunch.id).performTouchInput { longClick() }
        compose.waitForTag(TestTags.HISTORY_ADD_TAGS)
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + dinner.id).performClick()
        compose.onNodeWithTag(TestTags.HISTORY_ADD_TAGS).performClick()
        compose.waitForTag(TestTags.TAG_PICKER_ROW_PREFIX + snacks.id)
        compose.onNodeWithTag(TestTags.TAG_PICKER_ROW_PREFIX + snacks.id).performClick()
        compose.onNodeWithTag(TestTags.TAG_PICKER_DONE).performClick()

        listOf(lunch, dinner).forEach { expense ->
            compose.waitUntil(TIMEOUT_MILLIS) {
                compose
                    .onAllNodes(
                        hasText(SNACKS, substring = true) and
                            hasAnyAncestor(hasTestTag(TestTags.EXPENSE_ROW_PREFIX + expense.id)),
                        useUnmergedTree = true,
                    ).fetchSemanticsNodes()
                    .isNotEmpty()
            }
        }
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
