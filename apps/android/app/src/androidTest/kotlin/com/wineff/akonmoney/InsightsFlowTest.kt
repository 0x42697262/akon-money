package com.wineff.akonmoney

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Assert.assertNotEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale

private const val TIMEOUT_MILLIS = 20_000L
private const val V6_FIXTURE = "fixtures/synthetic-v6.db"
private const val INSIGHTS_TAB = "insights"
private const val TWELVE_MONTHS = "twelvemonths"
private const val FOOD = "Food"
private const val TITLE_SEPARATOR = " · "
private const val MONTH_PATTERN = "MMMM"

@RunWith(AndroidJUnit4::class)
class InsightsFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private lateinit var before: File

    @Before
    fun restoreTheSyntheticData() {
        TestData.reset()
        before = TestData.snapshot()
        TestData.restoreFixture(V6_FIXTURE)
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun putTheDataBack() {
        scenario?.close()
        TestData.restore(before)
    }

    @Test
    fun tappingACategoryOpensItsDrillDownWithItsExpenses() {
        compose.waitForTag(TestTags.NAV_PREFIX + INSIGHTS_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + INSIGHTS_TAB).performClick()
        compose.waitForTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS)
        compose.onNodeWithTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS).performClick()
        compose.waitForTag(TestTags.INSIGHTS_LIST)
        compose.waitUntil(TIMEOUT_MILLIS) {
            runCatching {
                compose
                    .onNodeWithTag(TestTags.INSIGHTS_LIST)
                    .performScrollToNode(hasTestTag(TestTags.INSIGHTS_ROW_PREFIX + FOOD))
            }.isSuccess
        }
        compose.onNodeWithTag(TestTags.INSIGHTS_ROW_PREFIX + FOOD).performClick()

        compose.waitForTag(TestTags.DRILL_TOTAL)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(expenseRow()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithTag(TestTags.DRILL_HISTORY).performClick()
        compose.waitForTag(TestTags.HISTORY_CHIP_PREFIX + "include")
    }

    @Test
    fun tappingAMonthBarInADrillDownSelectsThatMonthInPlace() {
        openFoodDrillDown()
        val month = YearMonth.now().minusMonths(1)
        val before = shownRows()
        val totalBefore = totalText()

        compose.onNodeWithTag(TestTags.DRILL_BAR_PREFIX + month).performClick()

        val title =
            FOOD + TITLE_SEPARATOR + month.format(DateTimeFormatter.ofPattern(MONTH_PATTERN, Locale.getDefault()))
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(title).fetchSemanticsNodes().isNotEmpty() }
        compose.waitUntil(TIMEOUT_MILLIS) { shownRows().isNotEmpty() && shownRows() != before }
        assertNotEquals(totalBefore, totalText())

        checkNotNull(scenario).onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForTag(TestTags.INSIGHTS_LIST)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.DRILL_TOTAL).fetchSemanticsNodes().isEmpty()
        }
    }

    private fun openFoodDrillDown() {
        compose.waitForTag(TestTags.NAV_PREFIX + INSIGHTS_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + INSIGHTS_TAB).performClick()
        compose.waitForTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS)
        compose.onNodeWithTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS).performClick()
        compose.waitForTag(TestTags.INSIGHTS_LIST)
        compose.waitUntil(TIMEOUT_MILLIS) {
            runCatching {
                compose
                    .onNodeWithTag(TestTags.INSIGHTS_LIST)
                    .performScrollToNode(hasTestTag(TestTags.INSIGHTS_ROW_PREFIX + FOOD))
            }.isSuccess
        }
        compose.onNodeWithTag(TestTags.INSIGHTS_ROW_PREFIX + FOOD).performClick()
        compose.waitForTag(TestTags.DRILL_TOTAL)
        compose.waitUntil(TIMEOUT_MILLIS) { shownRows().isNotEmpty() }
    }

    private fun shownRows(): List<String?> = compose.onAllNodes(expenseRow()).fetchSemanticsNodes().map {
        it.config.getOrElseNullable(SemanticsProperties.TestTag) { null }
    }

    private fun totalText(): String = compose
        .onNodeWithTag(TestTags.DRILL_TOTAL)
        .fetchSemanticsNode()
        .config[SemanticsProperties.Text]
        .joinToString()

    private fun expenseRow() = SemanticsMatcher("an expense row") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(TestTags.EXPENSE_ROW_PREFIX) ==
            true
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
