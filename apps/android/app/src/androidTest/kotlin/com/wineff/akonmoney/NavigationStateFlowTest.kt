package com.wineff.akonmoney

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime
import com.wineff.akonmoney.ui.feature.history.R as HistoryR
import com.wineff.akonmoney.ui.feature.home.R as HomeR

private const val TIMEOUT_MILLIS = 20_000L
private const val V6_FIXTURE = "fixtures/synthetic-v6.db"
private const val INSIGHTS_TAB = "insights"
private const val HISTORY_TAB = "history"
private const val MORE_TAB = "more"
private const val TAGS_ROW = "tags"
private const val DAYS = "days"
private const val TWELVE_MONTHS = "twelvemonths"
private const val DEEP_INDEX = 40
private const val MEDIUM_TIER = "Medium"
private const val TODAY_MINOR = 7_700L

@RunWith(AndroidJUnit4::class)
class NavigationStateFlowTest {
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
    fun insightsKeepsItsTabAfterADrillDown() {
        openTab(INSIGHTS_TAB)
        compose.waitForTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS)
        compose.onNodeWithTag(TestTags.INSIGHTS_RANGE_PREFIX + TWELVE_MONTHS).performClick()
        compose.onNodeWithTag(TestTags.INSIGHTS_TAB_PREFIX + DAYS).performClick()
        compose.waitUntil(TIMEOUT_MILLIS) {
            runCatching {
                compose
                    .onNodeWithTag(TestTags.INSIGHTS_LIST)
                    .performScrollToNode(hasTestTag(TestTags.INSIGHTS_ROW_PREFIX + MEDIUM_TIER))
            }.isSuccess
        }
        compose.onNodeWithTag(TestTags.INSIGHTS_ROW_PREFIX + MEDIUM_TIER).performClick()
        compose.waitForTag(TestTags.DRILL_TOTAL)

        pressBack()

        compose.waitForTag(TestTags.INSIGHTS_TAB_PREFIX + DAYS)
        compose.onNodeWithTag(TestTags.INSIGHTS_TAB_PREFIX + DAYS).assertIsSelected()
        compose.onNodeWithTag(TestTags.NAV_PREFIX + INSIGHTS_TAB).assertIsSelected()
    }

    @Test
    fun historyKeepsItsScrollPositionAfterEditingAnExpense() {
        openTab(HISTORY_TAB)
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodes(expenseRow()).fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithTag(TestTags.HISTORY_LIST).performScrollToIndex(DEEP_INDEX)
        compose.waitForIdle()
        val rowTag =
            compose
                .onAllNodes(expenseRow())
                .fetchSemanticsNodes()
                .last()
                .config[SemanticsProperties.TestTag]
        compose.onNodeWithTag(rowTag).performClick()
        compose.waitForTag(TestTags.EDIT_SAVE)

        pressBack()

        compose.waitForTag(TestTags.HISTORY_LIST)
        compose.waitForTag(rowTag)
        compose.onNodeWithTag(rowTag).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).assertIsSelected()
    }

    @Test
    fun homeKeepsTheCalendarPageAndDayAfterEditingAnExpense() {
        val today = LocalDate.now()
        val expense =
            runBlocking {
                TestData.container.expenses.create(
                    ExpenseDraft(DraftAmount.Minor(TODAY_MINOR), "Today", OffsetDateTime.now(), emptyList()),
                )
            }
        val calendar = string(HomeR.string.home_page_calendar)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(calendar) and isTab()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(calendar) and isTab()).performClick()
        compose.waitForTag(TestTags.HOME_CALENDAR_DAY_PREFIX + today.dayOfMonth)
        compose.onNodeWithTag(TestTags.HOME_CALENDAR_DAY_PREFIX + today.dayOfMonth).performClick()
        compose.waitForTag(TestTags.EXPENSE_ROW_PREFIX + expense.id)
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + expense.id).performClick()
        compose.waitForTag(TestTags.EDIT_SAVE)

        pressBack()

        compose.waitForTag(TestTags.EXPENSE_ROW_PREFIX + expense.id)
        compose.onNode(hasText(calendar) and isTab()).assertIsSelected()
        compose.onNodeWithTag(TestTags.EXPENSE_ROW_PREFIX + expense.id).assertIsDisplayed()
    }

    @Test
    fun historyKeepsTheMonthsPageAfterAnotherTabPushesAScreen() {
        openTab(HISTORY_TAB)
        val months = string(HistoryR.string.history_page_months)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(months) and isTab()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(months) and isTab()).performClick()
        compose.waitForTag(TestTags.HISTORY_MONTHS)

        openTab(MORE_TAB)
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW).performClick()
        compose.waitForTag(TestTags.TAGS_LIST)
        pressBack()
        openTab(HISTORY_TAB)

        compose.waitForTag(TestTags.HISTORY_MONTHS)
        compose.onNode(hasText(months) and isTab()).assertIsSelected()
    }

    private fun string(id: Int): String = InstrumentationRegistry.getInstrumentation().targetContext.getString(id)

    private fun openTab(tab: String) {
        compose.waitForTag(TestTags.NAV_PREFIX + tab)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + tab).performClick()
    }

    private fun pressBack() {
        checkNotNull(scenario).onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    private fun isTab() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun expenseRow() = tagPrefix(TestTags.EXPENSE_ROW_PREFIX)

    private fun tagPrefix(prefix: String) = SemanticsMatcher("tag starts with $prefix") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(prefix) == true
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
