package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.ui.core.TestTags
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.YearMonth
import kotlin.test.assertEquals

private const val BELOW_GRID_FROM_BOTTOM = 0.1f

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], qualifiers = "w360dp-h740dp")
class CalendarSwipeTest {
    @get:Rule
    val compose = createComposeRule()

    private var next = 0
    private var previous = 0
    private var month by mutableStateOf(YearMonth.of(2026, 11))
    private lateinit var pager: PagerState

    private fun showCalendar() {
        compose.setContent {
            AkonTheme {
                pager = rememberPagerState(initialPage = HomePage.Calendar.ordinal) { HomePage.entries.size }
                val calendar = requireNotNull(sampleState().calendar)
                HomeContent(
                    state =
                    sampleState().copy(
                        calendar =
                        calendar.copy(
                            month = month,
                            previous = calendar.grid.copy(month = month.minusMonths(1)),
                            next = calendar.grid.copy(month = month.plusMonths(1)),
                        ),
                    ),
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

    @Test
    fun `a swipe that starts on the grid changes month and keeps the page`() {
        showCalendar()

        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput { swipeLeft() }
        compose.waitForIdle()
        assertEquals(1 to 0, next to previous)

        compose.onNodeWithTag(TestTags.HOME_CALENDAR_GRID).performTouchInput { swipeRight() }
        compose.waitForIdle()
        assertEquals(1 to 1, next to previous)
        assertEquals(HomePage.Calendar.ordinal, pager.currentPage)
    }

    @Test
    fun `a swipe below the grid still changes the page`() {
        showCalendar()

        compose.onNodeWithTag(TestTags.HOME_PAGER).performTouchInput {
            val y = bottom - height * BELOW_GRID_FROM_BOTTOM
            swipe(Offset(left + EDGE_PX, y), Offset(right - EDGE_PX, y), SWIPE_MILLIS)
        }
        compose.waitForIdle()

        assertEquals(HomePage.Breakdown.ordinal, pager.currentPage)
        assertEquals(0 to 0, next to previous)
    }

    private companion object {
        const val SWIPE_MILLIS = 200L
        const val EDGE_PX = 10f
    }
}
