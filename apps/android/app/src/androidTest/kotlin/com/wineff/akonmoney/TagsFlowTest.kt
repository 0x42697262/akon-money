package com.wineff.akonmoney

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
import com.wineff.akonmoney.domain.preferences.PreferenceDefaults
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

private const val TIMEOUT_MILLIS = 10_000L
private const val MORE_TAB = "more"
private const val TAGS_ROW = "tags"
private const val TAG_NAME = "Ramen Test"
private const val FIRST_CATEGORY = "Noodles Test"
private const val RENAMED_CATEGORY = "Soup Test"

@RunWith(AndroidJUnit4::class)
class TagsFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun cleanAndLaunch() {
        TestData.reset()
        removeTestTag()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
        removeTestTag()
    }

    @Test
    fun aTagInANewCategoryFollowsTheCategoryRename() {
        compose.waitForTag(TestTags.NAV_PREFIX + MORE_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).performClick()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW).performClick()

        compose.waitForTag(TestTags.TAGS_NEW)
        compose.onNodeWithTag(TestTags.TAGS_NEW).performClick()
        compose.waitForTag(TestTags.TAG_EDITOR_NAME)
        compose.onNodeWithTag(TestTags.TAG_EDITOR_NAME).performTextReplacement(TAG_NAME)
        compose.onNodeWithTag(TestTags.TAG_EDITOR_NEW_CATEGORY).performScrollTo().performClick()
        compose.waitForTag(TestTags.TAG_EDITOR_NEW_CATEGORY_INPUT)
        compose.onNodeWithTag(
            TestTags.TAG_EDITOR_NEW_CATEGORY_INPUT,
        ).performScrollTo().performTextReplacement(FIRST_CATEGORY)
        compose.onNodeWithTag(TestTags.TAG_EDITOR_SAVE).performScrollTo().performClick()

        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.TAG_EDITOR).fetchSemanticsNodes().isEmpty()
        }
        val created = runBlocking { TestData.container.tags.tags().first().first { it.name == TAG_NAME } }
        compose.onNodeWithTag(TestTags.TAGS_LIST).performScrollToKey(TagsConstants.TAG_KEY_PREFIX + created.id)
        compose.waitForTag(TestTags.TAGS_HEADER_PREFIX + FIRST_CATEGORY)
        compose.waitForTag(TestTags.TAGS_ROW_PREFIX + created.id)

        compose.onNodeWithTag(TestTags.TAGS_MANAGE_CATEGORIES).performClick()
        compose.waitForTag(TestTags.CATEGORY_RENAME_PREFIX + FIRST_CATEGORY)
        compose.onNodeWithTag(TestTags.CATEGORY_RENAME_PREFIX + FIRST_CATEGORY).performScrollTo().performClick()
        compose.waitForTag(TestTags.CATEGORY_NAME_INPUT)
        compose.onNodeWithTag(TestTags.CATEGORY_NAME_INPUT).performTextReplacement(RENAMED_CATEGORY)
        compose.onNodeWithTag(TestTags.CATEGORY_NAME_CONFIRM).performClick()

        compose.waitForTag(TestTags.CATEGORY_RENAME_PREFIX + RENAMED_CATEGORY)
        compose.onNodeWithTag(TestTags.TAGS_LIST).performScrollToKey(TagsConstants.TAG_KEY_PREFIX + created.id)
        compose.waitForTag(TestTags.TAGS_HEADER_PREFIX + RENAMED_CATEGORY)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.TAGS_HEADER_PREFIX + FIRST_CATEGORY).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag(TestTags.TAGS_ROW_PREFIX + created.id).assertExists()
        val renamed = runBlocking { TestData.container.tags.tags().first().first { it.id == created.id } }
        assertEquals(RENAMED_CATEGORY, renamed.category)
        val categories = runBlocking { TestData.container.preferences.preferences().first().categories }
        assertEquals(RENAMED_CATEGORY, categories.last())
    }

    private fun removeTestTag() = runBlocking {
        val container = TestData.container
        container.tags.tags().first().filter { it.name == TAG_NAME }.forEach { container.tags.delete(it.id) }
        container.preferences.setCategories(PreferenceDefaults.categories)
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
