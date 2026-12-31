package com.wineff.akonmoney

import android.os.Bundle
import android.os.Parcel
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.ComposeTestRule
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ui.core.TestTags
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.roundToInt
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import com.wineff.akonmoney.ui.feature.history.R as HistoryR
import com.wineff.akonmoney.ui.feature.home.R as HomeR

private const val HISTORY_TAB = "history"
private const val MORE_TAB = "more"
private const val TAGS_ROW = "tags"
private const val FIRST_PAGE_INDEX = 140
private const val SECOND_PAGE_INDEX = 165
private const val TIMEOUT_MILLIS = 5_000L
private const val YESTERDAY_FIRST_ID = 3L
private const val MONTH_INDEX = 60
private const val PERIOD_CHIP = "period"
private const val STICKY_TOLERANCE_ROWS = 2

@RunWith(AndroidJUnit4::class)
@Config(application = TestApplication::class, sdk = [35], qualifiers = "w400dp-h1600dp")
class ProcessDeathTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private var controller: ActivityController<MainActivity>? = null

    @After
    fun close() {
        controller?.pause()?.stop()?.destroy()
    }

    @Test
    fun historyKeepsTabScrollPositionAndSelectionAcrossProcessDeath() {
        launch()
        openTab(HISTORY_TAB)
        compose.waitForTag(TestTags.HISTORY_LIST)
        compose.onNodeWithTag(TestTags.HISTORY_LIST).performScrollToIndex(FIRST_PAGE_INDEX)
        compose.waitForIdle()
        compose.onNodeWithTag(TestTags.HISTORY_LIST).performScrollToIndex(SECOND_PAGE_INDEX)
        compose.waitForIdle()
        val rowTag = rowClearOfTheStickyHeader()
        compose.onNodeWithTag(rowTag).performTouchInput { longClick() }
        compose.waitForTag(TestTags.HISTORY_SELECT_ALL)
        val firstVisible = visibleRowTags().first()

        killAndRestore()

        compose.waitForTag(rowTag)
        compose.onNodeWithTag(rowTag).assertIsDisplayed()
        compose.onNodeWithTag(TestTags.HISTORY_SELECT_ALL).assertIsDisplayed()
        assertEquals(firstVisible, visibleRowTags().first())
    }

    @Test
    fun historyKeepsTheMonthsPageAndSelectedDayAcrossProcessDeath() {
        launch()
        openTab(HISTORY_TAB)
        val months = string(HistoryR.string.history_page_months)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(months) and isTab()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(months) and isTab()).performClick()
        compose.waitForTag(TestTags.HISTORY_MONTHS)
        val day = LocalDate.now()
        val bar = TestTags.HISTORY_DAY_BAR_PREFIX + day
        compose.waitForTag(bar)
        compose.onNodeWithTag(bar).performClick()
        compose.waitForTag(TestTags.HISTORY_DAY_DETAIL_PREFIX + day)

        killAndRestore()

        compose.waitForTag(TestTags.HISTORY_DAY_DETAIL_PREFIX + day)
        compose.onNode(hasText(months) and isTab()).assertIsSelected()
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).assertIsSelected()
    }

    @Test
    fun historyKeepsAMonthFilterAndItsScrollPositionAcrossProcessDeath() {
        launch()
        openTab(HISTORY_TAB)
        val months = string(HistoryR.string.history_page_months)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(months) and isTab()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(months) and isTab()).performClick()
        val month = TestTags.HISTORY_MONTH_PREFIX + YearMonth.now().minusMonths(1)
        compose.waitForTag(month)
        compose.onNodeWithTag(month).performClick()
        compose.waitForTag(TestTags.HISTORY_LIST)
        compose.onNodeWithTag(TestTags.HISTORY_LIST).performScrollToIndex(MONTH_INDEX)
        compose.waitForIdle()
        val firstVisible = visibleRowTags().first()

        killAndRestore()

        compose.waitForTag(firstVisible)
        compose.onNodeWithTag(TestTags.HISTORY_CHIP_PREFIX + PERIOD_CHIP).assertIsDisplayed()
        compose.onNodeWithTag(firstVisible).assertIsDisplayed()
        assertTrue(firstVisible in visibleRowTags().take(STICKY_TOLERANCE_ROWS))

        checkNotNull(controller).get().onBackPressedDispatcher.onBackPressed()
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodesWithTag(TestTags.HISTORY_CHIP_PREFIX + PERIOD_CHIP).fetchSemanticsNodes().isEmpty()
        }
        compose.onNodeWithTag(TestTags.NAV_PREFIX + HISTORY_TAB).assertIsSelected()
    }

    @Test
    fun homeKeepsTheCalendarPageAndSelectedDayAcrossProcessDeath() {
        launch()
        val calendar = string(HomeR.string.home_page_calendar)
        compose.waitUntil(TIMEOUT_MILLIS) {
            compose.onAllNodes(hasText(calendar) and isTab()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNode(hasText(calendar) and isTab()).performClick()
        val today = LocalDate.now()
        assumeTrue(today.dayOfMonth > 1)
        val dayTag = TestTags.HOME_CALENDAR_DAY_PREFIX + today.minusDays(1).dayOfMonth
        val yesterdayRow = TestTags.EXPENSE_ROW_PREFIX + YESTERDAY_FIRST_ID
        compose.waitForTag(dayTag)
        compose.onNodeWithTag(dayTag).performClick()
        compose.waitForTag(yesterdayRow)

        killAndRestore()

        compose.waitForTag(dayTag)
        compose.onNode(hasText(calendar) and isTab()).assertIsSelected()
        compose.waitForTag(yesterdayRow)
        compose.onNodeWithTag(yesterdayRow).assertIsDisplayed()
    }

    @Test
    fun aPushedScreenAndItsTabSurviveProcessDeath() {
        launch()
        openTab(MORE_TAB)
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW)
        compose.onNodeWithTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW).performClick()
        compose.waitForTag(TestTags.TAGS_LIST)

        killAndRestore()

        compose.waitForTag(TestTags.TAGS_LIST)
        checkNotNull(controller).get().onBackPressedDispatcher.onBackPressed()
        compose.waitForTag(TestTags.MORE_ROW_PREFIX + TAGS_ROW)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + MORE_TAB).assertIsSelected()
    }

    private fun launch() {
        controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        compose.waitForIdle()
    }

    private fun killAndRestore() {
        val current = checkNotNull(controller)
        val saved = Bundle()
        current.pause().stop().saveInstanceState(saved).destroy()
        controller = Robolectric.buildActivity(MainActivity::class.java).setup(parcelled(saved))
        compose.waitForIdle()
    }

    private fun parcelled(bundle: Bundle): Bundle {
        val out = Parcel.obtain()
        val bytes =
            try {
                out.writeBundle(bundle)
                out.marshall()
            } finally {
                out.recycle()
            }
        val input = Parcel.obtain()
        return try {
            input.unmarshall(bytes, 0, bytes.size)
            input.setDataPosition(0)
            checkNotNull(input.readBundle(MainActivity::class.java.classLoader))
        } finally {
            input.recycle()
        }
    }

    private fun visibleRowTags(): List<String> = compose
        .onAllNodes(tagPrefix(TestTags.EXPENSE_ROW_PREFIX))
        .fetchSemanticsNodes()
        .map { it.config[SemanticsProperties.TestTag] }

    private fun rowClearOfTheStickyHeader(): String {
        val listTop = compose.onNodeWithTag(TestTags.HISTORY_LIST).fetchSemanticsNode().boundsInRoot.top
        return compose
            .onAllNodes(tagPrefix(TestTags.EXPENSE_ROW_PREFIX))
            .fetchSemanticsNodes()
            .first { row ->
                val shown = row.boundsInRoot
                shown.height.roundToInt() == row.size.height && shown.top >= listTop + row.size.height
            }.config[SemanticsProperties.TestTag]
    }

    private fun string(id: Int): String = ApplicationProvider.getApplicationContext<TestApplication>().getString(id)

    private fun openTab(tab: String) {
        compose.waitForTag(TestTags.NAV_PREFIX + tab)
        compose.onNodeWithTag(TestTags.NAV_PREFIX + tab).performClick()
        compose.waitForIdle()
    }

    private fun isTab() = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)

    private fun tagPrefix(prefix: String) = SemanticsMatcher("tag starts with $prefix") { node ->
        node.config.getOrElseNullable(SemanticsProperties.TestTag) { null }?.startsWith(prefix) == true
    }

    private fun ComposeTestRule.waitForTag(tag: String) = waitUntil(TIMEOUT_MILLIS) {
        onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
    }
}
