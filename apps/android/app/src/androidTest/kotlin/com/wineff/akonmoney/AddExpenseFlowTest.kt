package com.wineff.akonmoney

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TIMEOUT_MILLIS = 10_000L
private const val EXPECTED_TOTAL = "₱190"
private const val EXPECTED_RESULT = "= ₱190.00"
private const val EXPECTED_EXPRESSION = "120+35×2"
private const val RECREATE_NOTE = "Recreated lunch"
private val EXPRESSION_KEYS = listOf("1", "2", "0", "plus", "3", "5", "times", "2")

@RunWith(AndroidJUnit4::class)
class AddExpenseFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null

    @Before
    fun startWithEmptyDatabase() {
        TestData.reset()
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
    }

    @Test
    fun addingAnExpenseThroughTheSheetShowsItOnThePacePage() {
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.HOME_EMPTY).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.HOME_ADD_FIRST).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ADD_SAVE).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.ADD_SAVE).assertIsNotEnabled()

        EXPRESSION_KEYS.forEach { key -> compose.onNodeWithTag(TestTags.ADD_KEY_PREFIX + key).performClick() }
        compose.onNodeWithTag(TestTags.ADD_EXPRESSION, useUnmergedTree = true).assert(hasText(EXPECTED_EXPRESSION))
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(hasTestTag(TestTags.ADD_RESULT) and hasText(EXPECTED_RESULT), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        compose.onAllNodes(tagChip()).onFirst().performScrollTo().performClick()
        compose.onNodeWithTag(TestTags.ADD_SAVE).assertIsEnabled().performClick()

        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasText(EXPECTED_TOTAL) and hasAnyAncestor(hasTestTag(TestTags.HOME_PACE_AMOUNT)),
                    useUnmergedTree = true,
                ).fetchSemanticsNodes()
                .isNotEmpty()
        }
    }

    @Test
    fun theTypedDraftSurvivesActivityRecreation() {
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.HOME_EMPTY).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.HOME_ADD_FIRST).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.ADD_SAVE).fetchSemanticsNodes().isNotEmpty()
        }
        EXPRESSION_KEYS.forEach { key -> compose.onNodeWithTag(TestTags.ADD_KEY_PREFIX + key).performClick() }
        compose.onNodeWithTag(TestTags.ADD_NOTE).performTextInput(RECREATE_NOTE)

        requireNotNull(scenario).recreate()

        compose.waitUntil(TIMEOUT_MILLIS) {
            compose
                .onAllNodes(
                    hasTestTag(TestTags.ADD_EXPRESSION) and hasText(EXPECTED_EXPRESSION),
                    useUnmergedTree = true,
                )
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.ADD_NOTE).assert(hasText(RECREATE_NOTE))
    }

    private fun tagChip() = SemanticsMatcher("test tag starts with ${TestTags.TAG_CHIP_PREFIX}") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(TestTags.TAG_CHIP_PREFIX) ==
            true
    }
}
