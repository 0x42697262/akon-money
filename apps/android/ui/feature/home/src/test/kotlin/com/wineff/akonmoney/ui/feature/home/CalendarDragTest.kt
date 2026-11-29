package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val TODAY = LocalDate.of(2026, 11, 14)
private val NOV = YearMonth.of(2026, 11)
private const val SETTLE_MILLIS = 1_000L
private const val SLOP_PX = 40f
private const val STEP_PX = 100f
private const val FRAMES = 20
private const val SMALL_STEP_PX = 5f
private const val TOLERANCE_PX = 0.5f
private val MONTH_GAP = 16.dp

private fun grid(month: YearMonth): MonthGrid = MonthGrid(
    month = month,
    leadingBlanks = leadingBlanks(month, WeekStart.Monday),
    days =
    (1..month.lengthOfMonth()).map { day ->
        val date = month.atDay(day)
        CalendarDay(date, null, 0f, isHigh = false, isFuture = date.isAfter(TODAY), isToday = date == TODAY)
    },
)

private fun calendarOf(month: YearMonth, canGoNext: Boolean = true): CalendarMonth {
    val current = grid(month)
    return CalendarMonth(
        month = month,
        weekStart = WeekStart.Monday,
        leadingBlanks = current.leadingBlanks,
        days = current.days,
        selectedDay = null,
        selectedExpenses = emptyList(),
        selectedTotal = null,
        previous = grid(month.minusMonths(1)),
        next = if (canGoNext) grid(month.plusMonths(1)) else null,
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class CalendarDragTest {
    @get:Rule
    val compose = createComposeRule()

    private var month by mutableStateOf(NOV)
    private var next = 0
    private var previous = 0
    private var cellCompositions = 0
    private lateinit var pager: PagerState

    private fun show(canGoNext: Boolean = true) {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            AkonTheme(themeMode = ThemeMode.Dark) {
                pager = rememberPagerState(initialPage = HomePage.Calendar.ordinal) { HomePage.entries.size }
                CompositionLocalProvider(LocalDayCellProbe provides { cellCompositions++ }) {
                    HomeContent(
                        state = sampleState().copy(today = TODAY, calendar = calendarOf(month, canGoNext)),
                        pagerState = pager,
                        actions =
                        HomeActions(
                            onNextMonth = {
                                next++
                                month = month.plusMonths(1)
                            },
                            onPreviousMonth = {
                                previous++
                                month = month.minusMonths(1)
                            },
                        ),
                        snackbarHostState = remember { SnackbarHostState() },
                    )
                }
            }
        }
        frame()
    }

    private fun frame() = compose.mainClock.advanceTimeByFrame()

    private fun settle() = compose.mainClock.advanceTimeBy(SETTLE_MILLIS)

    private fun monthTag(month: YearMonth) = TestTags.HOME_CALENDAR_MONTH_PREFIX + month

    private fun monthX(month: YearMonth): Float =
        compose.onNodeWithTag(monthTag(month)).fetchSemanticsNode().positionInRoot.x

    private fun composed(month: YearMonth): Boolean = compose.onAllNodesWithTagCount(monthTag(month)) > 0

    private fun gridWidth(): Float =
        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).fetchSemanticsNode().size.width.toFloat()

    private fun drag(by: Float) {
        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput { moveBy(Offset(by, 0f)) }
        frame()
    }

    private fun press() {
        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput { down(center) }
        frame()
    }

    private fun release() {
        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput { up() }
        frame()
    }

    @Test
    fun `mid-drag the grid follows the finger and the next month slides in`() {
        show()
        val rest = monthX(NOV)
        assertTrue(!composed(NOV.plusMonths(1)))

        press()
        drag(-SLOP_PX)
        val started = monthX(NOV)
        drag(-STEP_PX)

        assertEquals(started - STEP_PX, monthX(NOV), TOLERANCE_PX)
        assertTrue(started < rest)
        assertTrue(composed(NOV.plusMonths(1)))
        val gap = with(compose.density) { MONTH_GAP.toPx() }
        assertEquals(monthX(NOV) + gridWidth() + gap, monthX(NOV.plusMonths(1)), TOLERANCE_PX)
        assertTrue(!composed(NOV.minusMonths(1)))
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `a short drag springs back and keeps the month`() {
        show()
        val rest = monthX(NOV)

        press()
        drag(-SLOP_PX)
        drag(-STEP_PX)
        release()
        settle()

        assertEquals(0 to 0, next to previous)
        assertEquals(NOV, month)
        assertEquals(rest, monthX(NOV), TOLERANCE_PX)
        assertTrue(!composed(NOV.plusMonths(1)))
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `a drag past the threshold animates to the neighbor and changes month when it settles`() {
        show()

        press()
        drag(SLOP_PX)
        drag(gridWidth() * 0.5f)
        release()
        assertEquals(0, previous)

        settle()

        assertEquals(1 to 0, previous to next)
        assertEquals(NOV.minusMonths(1), month)
        assertTrue(composed(NOV.minusMonths(1)))
        assertTrue(!composed(NOV))
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `a fast fling changes month even when the drag is short`() {
        show()

        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput {
            down(center)
            repeat(FAST_MOVES) {
                advanceEventTime(FAST_EVENT_MILLIS)
                moveBy(Offset(-FAST_STEP_PX, 0f))
            }
            up()
        }
        frame()
        assertTrue(FAST_MOVES * FAST_STEP_PX < gridWidth() * 0.35f)
        settle()

        assertEquals(1 to 0, next to previous)
        assertEquals(NOV.plusMonths(1), month)
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `at a bound the grid resists and snaps back`() {
        show(canGoNext = false)
        val rest = monthX(NOV)

        press()
        drag(-SLOP_PX)
        val started = monthX(NOV)
        drag(-gridWidth() * 0.5f)
        val moved = started - monthX(NOV)

        assertTrue(moved > 0f && moved < gridWidth() * 0.5f)
        assertTrue(!composed(NOV.plusMonths(1)))

        release()
        settle()
        assertEquals(0, next)
        assertEquals(rest, monthX(NOV), TOLERANCE_PX)
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `the arrows animate the same way and change month when it settles`() {
        show()

        compose.onNodeWithContentDescription(PREVIOUS_MONTH).performClick()
        frame()
        frame()
        assertEquals(0, previous)
        assertTrue(composed(NOV.minusMonths(1)))

        settle()
        assertEquals(1, previous)
        assertEquals(NOV.minusMonths(1), month)
    }

    @Test
    fun `day cells do not recompose while the drag moves`() {
        show()
        press()
        drag(-SLOP_PX)
        drag(-STEP_PX)
        val afterStart = cellCompositions

        repeat(FRAMES) { drag(-SMALL_STEP_PX) }

        assertEquals(afterStart, cellCompositions)
        assertTrue(abs(monthX(NOV)) > 0f)
    }

    @Test
    fun `mid-drag frame`() {
        show()
        press()
        drag(-SLOP_PX)
        drag(-gridWidth() * 0.4f)
        compose.onRoot().captureRoboImage("src/test/screenshots/d94-home-calendar-mid-drag.png")
    }

    private companion object {
        const val PREVIOUS_MONTH = "Previous month"
        const val FAST_MOVES = 4
        const val FAST_EVENT_MILLIS = 8L
        const val FAST_STEP_PX = 40f
    }
}

private fun ComposeContentTestRule.onAllNodesWithTagCount(tag: String): Int =
    onAllNodes(hasTestTag(tag)).fetchSemanticsNodes().size
