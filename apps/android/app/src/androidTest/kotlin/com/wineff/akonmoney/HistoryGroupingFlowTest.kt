package com.wineff.akonmoney

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.TestTags
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

private const val TIMEOUT_MILLIS = 10_000L
private const val HISTORY_TAB = "history"
private const val EARLY_DAY = 3
private const val LATE_DAY = 20
private const val AMOUNT_MINOR = 12_300L
private const val PERIOD_CHIP = "period"
private const val MONTH = "month_"
private const val WEEK = "week_"
private const val DAY = "day_"
private const val GROUP_MONTH = "month"

@RunWith(AndroidJUnit4::class)
class HistoryGroupingFlowTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var scenario: ActivityScenario<MainActivity>? = null
    private val month: YearMonth = YearMonth.now().minusMonths(1)
    private val lateDay: LocalDate = month.atDay(LATE_DAY)
    private lateinit var weekStart: LocalDate

    @Before
    fun seedAndLaunch() {
        TestData.reset()
        runBlocking {
            val container = TestData.container
            listOf(month.atDay(EARLY_DAY), lateDay).forEach { day ->
                val at = OffsetDateTime.of(
                    day,
                    LocalTime.NOON,
                    ZoneId.systemDefault().rules.getOffset(day.atStartOfDay()),
                )
                container.expenses.create(ExpenseDraft(DraftAmount.Minor(AMOUNT_MINOR), "Seed $day", at, emptyList()))
            }
            val first =
                if (container.preferences.preferences().first().weekStart == WeekStart.Sunday) {
                    DayOfWeek.SUNDAY
                } else {
                    DayOfWeek.MONDAY
                }
            weekStart = lateDay.with(TemporalAdjusters.previousOrSame(first))
        }
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After
    fun close() {
        scenario?.close()
        runBlocking { TestData.container.preferences.setHistoryGroup(HistoryGroup.Day) }
    }

    @Test
    fun monthHeaderStepsToWeeksThenDaysAndBackReturnsToWeeks() {
        compose.waitForTag(TestTags.NAV_PREFIX + HISTORY_TAB)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).performClick()
        compose.waitForTag(TestTags.HISTORY_FILTER)
        compose.onNodeWithTag(TestTags.HISTORY_FILTER).performClick()
        compose.waitForTag(TestTags.HISTORY_GROUP_PREFIX + GROUP_MONTH)
        compose.onNodeWithTag(TestTags.HISTORY_GROUP_PREFIX + GROUP_MONTH).performClick()
        compose.onNodeWithTag(TestTags.HISTORY_SHOW_RESULTS).performClick()

        val monthHeader = TestTags.HISTORY_HEADER_PREFIX + MONTH + month.atDay(1)
        compose.waitForTag(monthHeader)
        compose.onNodeWithTag(monthHeader).performClick()

        val weekHeader = TestTags.HISTORY_HEADER_PREFIX + WEEK + weekStart
        compose.waitForTag(weekHeader)
        compose.onNodeWithTag(TestTags.HISTORY_CHIP_PREFIX + PERIOD_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(weekHeader).performClick()

        val dayHeader = TestTags.HISTORY_HEADER_PREFIX + DAY + lateDay
        compose.waitForTag(dayHeader)

        checkNotNull(scenario).onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForTag(weekHeader)
        compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithTag(dayHeader).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).assertIsDisplayed()
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
