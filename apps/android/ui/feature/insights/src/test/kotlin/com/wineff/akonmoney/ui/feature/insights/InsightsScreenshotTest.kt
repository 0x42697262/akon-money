package com.wineff.akonmoney.ui.feature.insights

import androidx.compose.runtime.Composable
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.Highlight
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.navigation.InsightDrill
import com.wineff.akonmoney.ui.core.navigation.InsightDrillKind
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.core.theme.ThemeMode
import com.wineff.akonmoney.ui.feature.insights.drill.DrillActions
import com.wineff.akonmoney.ui.feature.insights.drill.DrillContent
import com.wineff.akonmoney.ui.feature.insights.drill.DrillDay
import com.wineff.akonmoney.ui.feature.insights.drill.DrillRow
import com.wineff.akonmoney.ui.feature.insights.drill.DrillState
import com.wineff.akonmoney.ui.feature.insights.drill.DrillTagChip
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth

private val NOV_1 = LocalDate.parse("2026-11-01")
private val NOV_30 = LocalDate.parse("2026-11-30")
private val TODAY = LocalDate.parse("2026-11-14")
private val PESO = CurrencyFormat("₱", 2)
private val FIRST_SPENT = LocalDate.parse("2024-03-07")
private val SELECTED_DAY = LocalDate.parse("2026-11-06")

private fun loaded(
    tab: InsightsTab,
    groupBy: GroupBy = GroupBy.Category,
    monthlyRange: MonthlyTotalsRange = MonthlyTotalsRange.SelectedPeriod,
): InsightsState {
    val window = Window(NOV_1, NOV_30)
    val report = sampleReport()
    val overview = sampleOverview(NOV_1, NOV_30)
    return InsightsState(
        loading = false,
        from = NOV_1,
        to = TODAY,
        tab = tab,
        groupBy = groupBy,
        overview = overviewUi(overview, report, report, groupBy, window, TODAY, PESO),
        categories = groupRows(report, groupBy, window, PESO),
        trends = trendsUi(report, report, monthlyRange, window, TODAY, PESO),
        days = daysUi(report, window, PESO),
    )
}

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-night-xhdpi")
class InsightsScreenshotTest {
    private fun capture(name: String, prefix: String = "t049", content: @Composable () -> Unit) {
        captureRoboImage("src/test/screenshots/$prefix-$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) { content() }
        }
    }

    @Test
    fun overview() = capture("overview") { InsightsContent(loaded(InsightsTab.Overview), InsightsActions()) }

    @Test
    fun overviewAll() = capture("overview-all") {
        val window = Window(FIRST_SPENT, TODAY)
        val report = sampleReport()
        val base = sampleOverview(FIRST_SPENT, TODAY)
        val overview =
            base.copy(
                categories = base.categories.map { it.copy(baseline = null, changePct = null) },
                highlights = base.highlights.filterIsInstance<Highlight.BiggestDay>(),
            )
        InsightsContent(
            InsightsState(
                loading = false,
                range = InsightsRange.All,
                from = FIRST_SPENT,
                to = TODAY,
                overview = overviewUi(overview, report, report, GroupBy.Category, window, TODAY, PESO),
            ),
            InsightsActions(),
        )
    }

    @Test
    fun categories() = capture("categories") {
        InsightsContent(loaded(InsightsTab.Categories, GroupBy.Tag), InsightsActions())
    }

    @Test
    fun trends() = capture("trends") { InsightsContent(loaded(InsightsTab.Trends), InsightsActions()) }

    @Test
    fun trendsLastTwelveMonths() = capture("trends-last-12") {
        InsightsContent(
            loaded(InsightsTab.Trends, monthlyRange = MonthlyTotalsRange.LastTwelveMonths),
            InsightsActions(),
        )
    }

    @Test
    fun days() = capture("days") { InsightsContent(loaded(InsightsTab.Days), InsightsActions()) }

    @Test
    fun reports() = capture("reports") { InsightsContent(loaded(InsightsTab.Reports), InsightsActions()) }

    @Test
    fun empty() = capture("empty") {
        InsightsContent(InsightsState(loading = false, empty = true, from = NOV_1, to = TODAY), InsightsActions())
    }

    @Test
    fun overviewSelectedMonth() = capture("overview-selected-month", "t056") {
        InsightsContent(loaded(InsightsTab.Overview).copy(selectedMonth = YearMonth.of(2026, 10)), InsightsActions())
    }

    @Test
    fun trendsSelectedDay() = capture("trends-selected-day", "t056") {
        InsightsContent(
            loaded(InsightsTab.Trends).copy(selectedMonth = YearMonth.of(2026, 11), selectedDay = SELECTED_DAY),
            InsightsActions(),
        )
    }

    @Test
    fun daysSelectedWeekday() = capture("days-selected-weekday", "t056") {
        InsightsContent(loaded(InsightsTab.Days).copy(selectedWeekday = DayOfWeek.SATURDAY), InsightsActions())
    }

    @Test
    fun drillDown() = capture("drill") { DrillContent(drillState(), DrillActions()) }

    @Test
    fun drillDownSelectedMonth() = capture("drill-selected-month", "t056") {
        DrillContent(
            drillState().copy(
                selectedMonth = YearMonth.of(2026, 10),
                from = LocalDate.parse("2026-10-01"),
                to = LocalDate.parse("2026-10-31"),
                total = "₱5,120",
                change = ChangeLabel.Percent("−3%", Trend.Down),
            ),
            DrillActions(),
        )
    }

    private fun drillState(): DrillState {
        val drill = sampleDrill(NOV_1, TODAY)
        return DrillState(
            loading = false,
            drill = InsightDrill(InsightDrillKind.Category, "Food", NOV_1, NOV_30),
            today = TODAY,
            from = NOV_1,
            to = TODAY,
            total = "₱7,210",
            change = ChangeLabel.Percent("+32%", Trend.Up),
            share = 39,
            count = 22,
            average = "₱328",
            months =
            drill.months.map {
                ChartBar(
                    it.month.toString(),
                    it.total,
                    it.month.monthValue == TODAY.monthValue,
                    money(it.total, PESO),
                )
            },
            tags = listOf(
                DrillTagChip(0, "Daily Food", "#F59E0B", "₱4,020"),
                DrillTagChip(1, "Grocery", "#22C55E", "₱2,370"),
            ),
            days =
            listOf(
                DrillDay(
                    TODAY,
                    "₱189",
                    listOf(
                        DrillRow(3, "Jollibee lunch", listOf("Daily Food"), FOOD_TAG, LocalTime.of(12, 20), "₱189"),
                    ),
                ),
                DrillDay(
                    TODAY.minusDays(1),
                    "₱1,223.75",
                    listOf(
                        DrillRow(
                            2,
                            "SM Supermarket",
                            listOf("Grocery"),
                            GROCERY_TAG,
                            LocalTime.of(18, 42),
                            "₱1,128.75",
                        ),
                        DrillRow(
                            1,
                            "Lunch, carinderia",
                            listOf("Daily Food"),
                            FOOD_TAG,
                            LocalTime.of(12, 5),
                            "₱95",
                        ),
                    ),
                ),
            ),
            history = HistorySeed(),
        )
    }
}
