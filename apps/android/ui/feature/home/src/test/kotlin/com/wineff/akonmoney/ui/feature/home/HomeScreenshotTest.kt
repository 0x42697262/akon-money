package com.wineff.akonmoney.ui.feature.home

import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.format.formatCompact
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

private val TODAY = LocalDate.of(2026, 11, 14)
private val DAILY_FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
private val GRAB = Tag(2, "Transport", "#30B0C7", "Other", false)
private val COFFEE = Tag(3, "Coffee", "#A2845E", "Food", false)
private val GADGETS = Tag(4, "Gadgets", "#AF52DE", "Shopping", false)

private val lunch = ExpenseItem(1, "Jollibee lunch", listOf(DAILY_FOOD), TODAY, LocalTime.of(12, 20), "₱189", false)
private val grab = ExpenseItem(2, "Grab to office", listOf(GRAB), TODAY, LocalTime.of(8, 5), "₱245", false)
private val coffee = ExpenseItem(3, "7-Eleven coffee", listOf(COFFEE), TODAY, LocalTime.of(7, 40), "₱86", false)
private val headphones =
    ExpenseItem(4, "Headphones", listOf(GADGETS), TODAY.withDayOfMonth(8), LocalTime.of(15, 0), "₱3,499", false)

private val dayTotals =
    mapOf(
        1 to 820.0, 2 to 1_400.0, 3 to 4_100.0, 4 to 610.0, 5 to 540.0, 6 to 930.0, 7 to 1_600.0,
        8 to 2_200.0, 9 to 880.0, 10 to 480.0, 11 to 760.0, 12 to 390.0, 13 to 1_300.0, 14 to 520.0,
    )

private fun sampleCalendar(): CalendarMonth {
    val month = YearMonth.from(TODAY)
    val max = dayTotals.values.max()
    return CalendarMonth(
        month = month,
        weekStart = WeekStart.Monday,
        leadingBlanks = month.atDay(1).dayOfWeek.value - 1,
        days =
        (1..month.lengthOfMonth()).map { day ->
            val total = dayTotals[day]
            CalendarDay(
                date = month.atDay(day),
                total = total?.let { formatCompact(it) },
                level = ((total ?: 0.0) / max).toFloat(),
                isHigh = day == 3,
                isFuture = day > TODAY.dayOfMonth,
                isToday = day == TODAY.dayOfMonth,
            )
        },
        selectedDay = TODAY,
        selectedExpenses = listOf(lunch, grab),
        selectedTotal = "₱520",
    )
}

internal fun sampleState(): HomeState = HomeState(
    today = TODAY,
    load = LoadState.Content,
    pace =
    PaceSummary(
        dayOfMonth = 14,
        daysInMonth = 30,
        spent = "₱18,420",
        change = "₱1,440",
        changePercent = "+8%",
        trend = Trend.Up,
        previousMonth = YearMonth.of(2026, 10),
        projected = "₱39,800",
        previousTotal = "₱36,950",
        progress = 0.46f,
        tick = 0.42f,
    ),
    whereItWent =
    WhereItWent(
        listOf(
            ShareSlice("Food", "#FF9500", "₱7,210", 0.39f),
            ShareSlice("Bills", "#30B0C7", "₱5,400", 0.29f),
            ShareSlice("Shopping", "#AF52DE", "₱2,130", 0.12f),
            ShareSlice("Health", "#FF3B30", "₱2,050", 0.11f),
        ),
        restFraction = 0.09f,
    ),
    todayExpenses = listOf(lunch, grab, coffee),
    todayTotal = "₱520",
    breakdown =
    Breakdown(
        groupBy = GroupBy.Category,
        total = "₱18,420",
        count = 41,
        dayOfMonth = 14,
        rows =
        listOf(
            BreakdownRow("Food", "#FF9500", "₱7,210", 1f, BreakdownChange.Percent("+32%", Trend.Up)),
            BreakdownRow("Bills", "#30B0C7", "₱5,400", 0.75f, BreakdownChange.Percent("+2%", Trend.Flat)),
            BreakdownRow("Shopping", "#AF52DE", "₱2,130", 0.3f, BreakdownChange.Percent("−11%", Trend.Down)),
            BreakdownRow("Health", "#FF3B30", "₱2,050", 0.28f, BreakdownChange.Percent("−24%", Trend.Down)),
            BreakdownRow("Other", "#8E8E93", "₱1,630", 0.22f, BreakdownChange.New),
        ),
        biggest = headphones,
    ),
    calendar = sampleCalendar(),
)

private const val LARGE_TEXT_SCALE = 2f
private const val LARGE_TEXT_QUALIFIERS = "w360dp-h1600dp-xhdpi"

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class HomeScreenshotTest {
    @Test
    fun s1Pace() = capture("s1-home-pace", sampleState(), HomePage.Pace)

    @Test
    fun s2Empty() = capture("s2-home-empty", HomeState(today = TODAY, load = LoadState.Empty), HomePage.Pace)

    @Test
    fun s9Breakdown() = capture("s9-home-breakdown", sampleState(), HomePage.Breakdown)

    @Test
    @Config(fontScale = LARGE_TEXT_SCALE, qualifiers = LARGE_TEXT_QUALIFIERS)
    fun s9BreakdownLargeText() = capture("s9-home-breakdown-font-200", sampleState(), HomePage.Breakdown)

    @Test
    fun s10Calendar() = capture("s10-home-calendar", sampleState(), HomePage.Calendar)

    @Test
    fun calendarWeekStartsSunday() {
        val calendar = sampleCalendar()
        val sunday =
            calendar.copy(
                weekStart = WeekStart.Sunday,
                leadingBlanks = leadingBlanks(calendar.month, WeekStart.Sunday),
            )
        capture("t047-home-calendar-sunday", sampleState().copy(calendar = sunday), HomePage.Calendar)
    }

    private fun capture(name: String, state: HomeState, page: HomePage) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                val pagerState = rememberPagerState(initialPage = page.ordinal) { HomePage.entries.size }
                HomeContent(
                    state = state,
                    pagerState = pagerState,
                    actions = HomeActions(),
                    snackbarHostState = remember { SnackbarHostState() },
                )
            }
        }
    }
}
