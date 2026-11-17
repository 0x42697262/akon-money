package com.wineff.akonmoney

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.feature.tags.TagsConstants
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.OffsetDateTime

private const val TIMEOUT_MILLIS = 10_000L
private const val MORE_TAB = "more"
private const val HISTORY_TAB = "history"
private const val TAGS_ROW = "tags"
private const val DAILY_FOOD = "Daily Food"
private const val ICON = "coffee_maker"
private const val ICON_SEARCH = "coffee maker"
private const val LUNCH_MINOR = 18_900L

@RunWith(AndroidJUnit4::class)
class TagIconFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var food: Tag
    private lateinit var lunch: Expense

    @Before
    fun seedAndLaunch() {
        TestData.reset()
        runBlocking {
            val container = TestData.container
            food = container.tags.tags().first().first { it.name == DAILY_FOOD }
            container.preferences.setTagIcon(food.id, null)
            lunch =
                container.expenses.create(
                    ExpenseDraft(DraftAmount.Minor(LUNCH_MINOR), "Lunch", OffsetDateTime.now(), listOf(food.id)),
                )
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
        runBlocking { TestData.container.preferences.setTagIcon(food.id, null) }
    }

    @Test
    fun aPickedTagIconShowsOnTheHistoryRow() {
        compose.waitForTag(TestTags.NAV_PREFIX + MORE_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).performClick()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW).performClick()
        compose.waitForTag(TestTags.TAGS_LIST)
        compose.onNodeWithTag(TestTags.TAGS_LIST).performScrollToKey(TagsConstants.TAG_KEY_PREFIX + food.id)
        compose.onNodeWithTag(TestTags.TAGS_ROW_PREFIX + food.id).performClick()

        compose.waitForTag(TestTags.TAG_EDITOR_ICON)
        compose.onNodeWithTag(TestTags.TAG_EDITOR_ICON).performScrollTo().performClick()
        compose.waitForTag(TestTags.ICON_PICKER_SEARCH)
        compose.onNodeWithTag(TestTags.ICON_PICKER_SEARCH).performTextReplacement(ICON_SEARCH)
        compose.waitForTag(TestTags.ICON_PICKER_ITEM_PREFIX + ICON, unmerged = true)
        compose.onNodeWithTag(TestTags.ICON_PICKER_ITEM_PREFIX + ICON, useUnmergedTree = true).performClick()
        compose.waitForTag(TestTags.TAG_EDITOR_SAVE)
        compose.onNodeWithTag(TestTags.TAG_EDITOR_SAVE).performScrollTo().performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.TAG_EDITOR).fetchSemanticsNodes().isEmpty()
        }
        val saved = runBlocking { TestData.container.preferences.preferences().first().tagIcons }
        assertEquals(ICON, saved[food.id])

        scenario?.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasTestTag(TestTags.TAG_AVATAR_SYMBOL_PREFIX + ICON) and
                        hasAnyAncestor(hasTestTag(TestTags.EXPENSE_ROW_PREFIX + lunch.id)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    private fun ComposeTestRule.waitForTag(tag: String, unmerged: Boolean = false) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag, useUnmergedTree = unmerged).fetchSemanticsNodes().isNotEmpty()
    }
}
