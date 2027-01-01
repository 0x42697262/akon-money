package com.wineff.akonmoney.ui.feature.history

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.components.chart.LocalChartSelectMode
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.formatMoney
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
import java.util.Locale

private val TODAY = LocalDate.of(2026, 11, 14)
private val PESO = CurrencyFormat("₱", 2)
private val GROCERY = Tag(5, "Grocery", "#34C759", "Food", false)
private val SAMPLE_TAGS = listOf(FOOD, COFFEE, SAVINGS, TRANSPORT, GROCERY)

private fun item(id: Long, note: String, tag: Tag, day: LocalDate, time: LocalTime, minor: Long) = HistoryItem(
    id = id,
    note = note,
    tags = listOf(tag),
    date = day,
    time = time,
    amount = formatMoney(minor, PESO),
    amountMinor = minor,
    isTransfer = tag.isTransfer,
)

private val ITEMS =
    listOf(
        item(1, "Jollibee lunch", FOOD, TODAY, LocalTime.of(12, 20), 18_900),
        item(2, "Grab to office", TRANSPORT, TODAY, LocalTime.of(8, 5), 24_500),
        item(3, "7-Eleven coffee", COFFEE, TODAY, LocalTime.of(7, 40), 8_600),
        item(4, "SM Supermarket", GROCERY, TODAY.minusDays(1), LocalTime.of(18, 42), 112_875),
        item(5, "Carinderia", FOOD, TODAY.minusDays(1), LocalTime.of(12, 5), 9_500),
        item(6, "To GCash savings", SAVINGS, TODAY.minusDays(1), LocalTime.of(9, 0), 500_000),
        item(7, "MRT load", TRANSPORT, TODAY.minusDays(2), LocalTime.of(7, 55), 30_000),
    )

private const val RENT_DAY = 1
private const val RENT_MINOR = 1_500_000L
private const val SAVINGS_DAY = 5
private const val SAVINGS_MINOR = 500_000L
private val NOVEMBER_DAYS =
    listOf(
        72_000L, 122_000, 361_000, 54_000, 47_000, 83_000, 140_000, 195_000, 76_000, 43_000, 65_000, 39_000,
        115_000, 52_000,
    ).mapIndexed { index, spent -> DaySummary(TODAY.withDayOfMonth(index + 1), spent, 3, 0) }
        .map { day ->
            when (day.date.dayOfMonth) {
                RENT_DAY -> day.copy(spentMinor = day.spentMinor + RENT_MINOR, recurringMinor = RENT_MINOR)
                SAVINGS_DAY -> day.copy(transferCount = 1, transferMinor = SAVINGS_MINOR)
                else -> day
            }
        }
private val OCTOBER_DAYS =
    (1..31).map { day -> DaySummary(LocalDate.of(2026, 10, day), 60_000L + (day * 37_919L) % 180_000, 3, 0) }
private val SEPTEMBER_DAYS =
    (1..30).map { day -> DaySummary(LocalDate.of(2026, 9, day), 70_000L + (day * 46_133L) % 170_000, 3, 0) }

private const val NOVEMBER_NORMAL_DAILY = 160_000L
private const val OCTOBER_NORMAL_DAILY = 150_000L
private const val NOVEMBER_CHANGE = 0.18
private const val OCTOBER_CHANGE = -0.05
private val SAMPLE_CURVES =
    listOf(
        sampleCurve(
            YearMonth.from(TODAY),
            NOVEMBER_DAYS.map { it.spentMinor },
            TODAY,
            NOVEMBER_NORMAL_DAILY,
            NOVEMBER_CHANGE,
        ),
        sampleCurve(
            YearMonth.of(2026, 10),
            OCTOBER_DAYS.map {
                it.spentMinor
            },
            TODAY,
            OCTOBER_NORMAL_DAILY,
            OCTOBER_CHANGE,
        ),
        sampleCurve(YearMonth.of(2026, 9), SEPTEMBER_DAYS.map { it.spentMinor }, TODAY),
    )

internal fun sampleState(
    filter: HistoryFilter = HistoryFilter(),
    selection: Selection? = null,
    preferred: HistoryGroup = HistoryGroup.None,
): HistoryState {
    val group = filter.timelineGroup(preferred)
    val days = NOVEMBER_DAYS + OCTOBER_DAYS + SEPTEMBER_DAYS
    val range = filter.range(TODAY)
    val inRange =
        days.filter { day ->
            (range.from == null || !day.date.isBefore(range.from)) && (range.to == null || !day.date.isAfter(range.to))
        }
    val summaries =
        listOf(
            DaySummary(TODAY, 52_000, 3, 0),
            DaySummary(TODAY.minusDays(1), 122_375, 2, 1),
            DaySummary(TODAY.minusDays(2), 39_000, 2, 0),
        )
    return HistoryState(
        today = TODAY,
        load = LoadState.Content,
        filter = filter,
        group = group,
        activeFilters = activeFilters(filter, SAMPLE_TAGS.associateBy { it.id }, PESO, group),
        summary = timelineSummary(inRange, PESO).takeIf { group.isSummary || filter.drillSteps.isNotEmpty() },
        entries =
        if (group.isSummary) {
            summaryRows(inRange, group, TODAY, PESO, WeekStart.Monday, Locale.US).map(TimelineEntry::Summary)
        } else {
            timelineEntries(
                ITEMS.filter {
                    (filter.includeTagIds.isEmpty() || it.tags.any { tag -> tag.id in filter.includeTagIds }) &&
                        (range.from == null || !it.date.isBefore(range.from)) &&
                        (range.to == null || !it.date.isAfter(range.to))
                },
                group,
                summaries.associateBy { it.date },
                TODAY,
                PESO,
                WeekStart.Monday,
                Locale.US,
            )
        },
        total = 41,
        monthTotals = mapOf(YearMonth.from(TODAY) to "₱18,420"),
        months = monthCards(days, TODAY, PESO, curves = SAMPLE_CURVES),
        options =
        FilterOptions(
            groups = tagGroups(SAMPLE_TAGS, listOf("Food", "Banking", "Other")),
            includeTags = filter.includeTagIds.mapNotNull { id -> SAMPLE_TAGS.firstOrNull { it.id == id } },
            excludeTags = filter.excludeTagIds.mapNotNull { id -> SAMPLE_TAGS.firstOrNull { it.id == id } },
            maxAmountMinor = 1_000_000,
            currency = PESO,
        ),
        selection = selection,
    )
}

private val DAY_13 = LocalDate.of(2026, 11, 13)

private val TAG_FILTER =
    HistoryFilter(
        period = Period.ThisMonth,
        includeTagIds = listOf(FOOD.id, COFFEE.id),
        excludeTagIds = listOf(SAVINGS.id),
    )

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class HistoryScreenshotTest {
    @Test
    fun s5Timeline() = capture("s5-history-timeline", sampleState(), HistoryPage.Timeline)

    @Test
    fun s6FilterSheet() {
        val filter =
            HistoryFilter(
                period = Period.ThisMonth,
                includeTagIds = listOf(FOOD.id, COFFEE.id),
                excludeTagIds = listOf(SAVINGS.id),
                minAmountMinor = 10_000,
                maxAmountMinor = 500_000,
            )
        captureRoboImage("src/test/screenshots/s6-history-filter.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                Surface { FilterSheetContent(state = sampleState(filter), actions = HistoryActions()) }
            }
        }
    }

    @Test
    fun s6FilterSheetLight() {
        captureRoboImage("src/test/screenshots/s6-history-filter-light.png") {
            AkonTheme(themeMode = ThemeMode.Light) {
                Surface { FilterSheetContent(state = sampleState(TAG_FILTER), actions = HistoryActions()) }
            }
        }
    }

    @Test
    @Config(fontScale = 2f)
    fun s6FilterSheetLargeText() {
        captureRoboImage("src/test/screenshots/s6-history-filter-font-200.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                Surface { FilterSheetContent(state = sampleState(TAG_FILTER), actions = HistoryActions()) }
            }
        }
    }

    @Test
    fun s6FilterTagPicker() = captureFilterTags("s6-history-filter-tags", ThemeMode.Dark)

    @Test
    fun s6FilterTagPickerLight() = captureFilterTags("s6-history-filter-tags-light", ThemeMode.Light)

    @Test
    @Config(fontScale = 2f)
    fun s6FilterTagPickerLargeText() = captureFilterTags("s6-history-filter-tags-font-200", ThemeMode.Dark)

    private fun captureFilterTags(name: String, theme: ThemeMode) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = theme) {
                Surface {
                    FilterTagPickerContent(HistoryDialog.FilterTags(), sampleState(TAG_FILTER), HistoryActions())
                }
            }
        }
    }

    @Test
    fun s7MultiSelect() = capture(
        "s7-history-select",
        sampleState(selection = Selection(3, "₱520", setOf(1L, 2L, 3L), listOf(FOOD, TRANSPORT, COFFEE))),
        HistoryPage.Timeline,
    )

    @Test
    fun bulkAddTagsPicker() = captureTagPicker(
        "t088-history-add-tags-picker",
        HistoryDialog.AddTags,
        BulkTagPicker(
            tagGroups(SAMPLE_TAGS, listOf("Food", "Banking", "Other")),
            TagPickerState(listOf(COFFEE.id, TRANSPORT.id), query = "co", category = "Food"),
        ),
    )

    @Test
    fun bulkRemoveTagsPicker() = captureTagPicker(
        "t088-history-remove-tags-picker",
        HistoryDialog.RemoveTags,
        BulkTagPicker(
            tagGroups(listOf(FOOD, TRANSPORT, COFFEE), listOf("Food", "Banking", "Other")),
            TagPickerState(listOf(FOOD.id)),
        ),
    )

    private fun captureTagPicker(name: String, dialog: HistoryDialog, picker: BulkTagPicker) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                Surface { BulkTagPickerContent(dialog, picker, HistoryActions()) }
            }
        }
    }

    @Test
    fun s8Chips() = capture(
        "s8-history-chips",
        sampleState(
            HistoryFilter(
                period = Period.ThisMonth,
                includeTagIds = listOf(FOOD.id, TRANSPORT.id),
                excludeTagIds = listOf(SAVINGS.id),
            ),
        ),
        HistoryPage.Timeline,
        snackbar = true,
    )

    @Test
    fun s8AmountSort() = capture(
        "s8-history-by-amount",
        sampleState(HistoryFilter(sort = ExpenseSort.HighestAmount)),
        HistoryPage.Timeline,
    )

    @Test
    fun groupedByMonth() = capture(
        "t071-history-group-month",
        sampleState(preferred = HistoryGroup.Month),
        HistoryPage.Timeline,
    )

    @Test
    fun groupedByWeek() = capture(
        "t071-history-group-week",
        sampleState(preferred = HistoryGroup.Week),
        HistoryPage.Timeline,
    )

    @Test
    fun groupedByDay() = capture(
        "t071-history-group-day",
        sampleState(preferred = HistoryGroup.Day),
        HistoryPage.Timeline,
    )

    @Test
    fun drilledIntoAMonth() = capture(
        "t071-history-drill-month",
        sampleState(
            HistoryFilter().drillInto(TimelineGroup.Month, TODAY.withDayOfMonth(1), TODAY.withDayOfMonth(30)),
            preferred = HistoryGroup.Month,
        ),
        HistoryPage.Timeline,
    )

    @Test
    fun drilledIntoADay() = capture(
        "t071-history-drill-day",
        sampleState(
            HistoryFilter()
                .drillInto(TimelineGroup.Month, TODAY.withDayOfMonth(1), TODAY.withDayOfMonth(30))
                .drillInto(TimelineGroup.Week, LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15))
                .drillInto(TimelineGroup.Day, TODAY.minusDays(1), TODAY.minusDays(1)),
            preferred = HistoryGroup.Month,
        ),
        HistoryPage.Timeline,
    )

    @Test
    fun s11Months() = capture("s11-history-months", sampleState(), HistoryPage.Months)

    @Test
    fun monthsWithoutEnoughHistory() {
        val young = SAMPLE_CURVES.map { it.copy(normal = null, lastMonth = emptyList(), changeVsNormal = null) }
        val days = NOVEMBER_DAYS + OCTOBER_DAYS + SEPTEMBER_DAYS
        capture(
            "t091-history-months-not-enough-history",
            sampleState().copy(months = monthCards(days, TODAY, PESO, curves = young)),
            HistoryPage.Months,
        )
    }

    @Test
    fun monthsSelectedDay() = captureMonths("t056-history-months-selected-day", DayRange(DAY_13, DAY_13))

    @Test
    fun monthsRange() = captureMonths("d96-history-months-range", DayRange(DAY_13.minusDays(5), DAY_13))

    @Test
    fun monthsRangeIgnoresIncludeExcludeMode() = captureMonths(
        "d96-history-months-range-tri-mode",
        DayRange(DAY_13.minusDays(5), DAY_13),
        ChartSelectMode.Tri,
    )

    private fun captureMonths(name: String, range: DayRange, mode: ChartSelectMode = ChartSelectMode.Multi) {
        val state = sampleState()
        val days =
            state.months[0]
                .bars
                .filter { it.fraction > 0f && !it.isFuture && it.date in range.start..range.end }
                .map { it.date }
                .sortedDescending()
        val months =
            state.months.mapIndexed { index, card ->
                if (index == 0) {
                    card.copy(
                        range = range,
                        selectedDays =
                        SelectedDays(
                            range,
                            days,
                            card.bars.first { it.date == days.first() }.amount,
                            ITEMS.filter { it.date in days },
                        ),
                    )
                } else {
                    card
                }
            }
        capture(name, state.copy(months = months), HistoryPage.Months, mode = mode)
    }

    private fun capture(
        name: String,
        state: HistoryState,
        page: HistoryPage,
        snackbar: Boolean = false,
        mode: ChartSelectMode = ChartSelectMode.Multi,
    ) {
        captureRoboImage("src/test/screenshots/$name.png") {
            AkonTheme(themeMode = ThemeMode.Dark) {
                val pagerState = rememberPagerState(initialPage = page.ordinal) { HistoryPage.entries.size }
                val snackbarHostState = remember { SnackbarHostState() }
                if (snackbar) {
                    LaunchedEffect(Unit) {
                        snackbarHostState.showSnackbar(
                            "Expense deleted",
                            "UNDO",
                            duration = SnackbarDuration.Indefinite,
                        )
                    }
                }
                CompositionLocalProvider(LocalChartSelectMode provides mode) {
                    HistoryContent(
                        state = state,
                        pagerState = pagerState,
                        listState = rememberLazyListState(),
                        actions = HistoryActions(),
                        snackbarHostState = snackbarHostState,
                    )
                }
            }
        }
    }
}
