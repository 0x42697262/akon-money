package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.DayLabel
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val PESO = CurrencyFormat("₱", 2)
private val SAT = LocalDate.of(2026, 11, 14)

private fun item(id: Long, day: LocalDate, minor: Long, transfer: Boolean = false) = HistoryItem(
    id = id,
    note = "n$id",
    tags = emptyList(),
    date = day,
    time = LocalTime.NOON,
    amount = "₱$minor",
    amountMinor = minor,
    isTransfer = transfer,
)

private val ITEMS =
    listOf(
        item(1, SAT, 18_900),
        item(2, SAT.minusDays(2), 25_200),
        item(3, SAT.minusDays(5), 500_000, transfer = true),
        item(4, SAT.minusDays(6), 349_900),
        item(5, LocalDate.of(2026, 10, 30), 10_000),
    )

private val SUMMARY_LIST =
    listOf(
        DaySummary(SAT, 18_900, 1, 0),
        DaySummary(SAT.minusDays(2), 25_200, 1, 0),
        DaySummary(SAT.minusDays(5), 0, 0, 1, transferMinor = 500_000),
        DaySummary(SAT.minusDays(6), 349_900, 1, 0),
        DaySummary(LocalDate.of(2026, 10, 30), 10_000, 1, 0),
    )
private val SUMMARIES = SUMMARY_LIST.associateBy { it.date }

private fun headers(group: TimelineGroup): List<TimelineEntry.Day> =
    timelineEntries(ITEMS, group, SUMMARIES, SAT, PESO, WeekStart.Monday, Locale.US)
        .filterIsInstance<TimelineEntry.Day>()

private fun rows(group: TimelineGroup, weekStart: WeekStart = WeekStart.Monday, oldestFirst: Boolean = false) =
    summaryRows(SUMMARY_LIST, group, SAT, PESO, weekStart, Locale.US, oldestFirst)

class HistoryGroupingTest {
    @Test
    fun `the old day mode is now none and every summary level maps to its own group`() {
        assertEquals(TimelineGroup.Timeline, HistoryFilter().timelineGroup(HistoryGroup.None))
        assertEquals(TimelineGroup.Day, HistoryFilter().timelineGroup(HistoryGroup.Day))
        assertEquals(TimelineGroup.Week, HistoryFilter().timelineGroup(HistoryGroup.Week))
        assertEquals(TimelineGroup.Month, HistoryFilter().timelineGroup(HistoryGroup.Month))
        assertEquals(
            TimelineGroup.Plain,
            HistoryFilter(sort = ExpenseSort.HighestAmount).timelineGroup(HistoryGroup.Month),
        )
    }

    @Test
    fun `week summaries follow week start, count every expense and total only spending`() {
        val monday = rows(TimelineGroup.Week)
        assertEquals(
            listOf(
                LocalDate.of(2026, 11, 9) to LocalDate.of(2026, 11, 15),
                LocalDate.of(2026, 11, 2) to LocalDate.of(2026, 11, 8),
                LocalDate.of(2026, 10, 26) to LocalDate.of(2026, 11, 1),
            ),
            monday.map { it.from to it.to },
        )
        assertEquals(listOf("Nov 9 – 15", "Nov 2 – 8", "Oct 26 – Nov 1"), monday.map { it.label })
        assertEquals(listOf("₱441", "₱3,499", "₱100"), monday.map { it.total })
        assertEquals(listOf(3, 1, 1), monday.map { it.count })
        assertEquals(listOf(3, 1, 1), monday.map { it.days })
        assertEquals(1f, monday[1].fraction)
        assertEquals(44_100f / 349_900f, monday[0].fraction)

        val sunday = rows(TimelineGroup.Week, WeekStart.Sunday)
        assertEquals(LocalDate.of(2026, 11, 8) to LocalDate.of(2026, 11, 14), sunday[0].from to sunday[0].to)
        assertEquals("₱3,940", sunday[0].total)
    }

    @Test
    fun `month and day summaries use readable labels and can run oldest first`() {
        val months = rows(TimelineGroup.Month)
        assertEquals(listOf("November 2026", "October 2026"), months.map { it.label })
        assertEquals(listOf("₱3,940", "₱100"), months.map { it.total })
        assertEquals(listOf(4, 1), months.map { it.count })
        assertEquals(LocalDate.of(2026, 11, 30), months[0].to)
        assertEquals(TimelineGroup.Month, months[0].level)

        val days = rows(TimelineGroup.Day)
        assertEquals("Sat, Nov 14", days[0].label)
        assertEquals("Fri, Oct 30", days.last().label)
        assertEquals(SAT to SAT, days[0].from to days[0].to)
        assertEquals(
            listOf("Fri, Oct 30", "Sun, Nov 8"),
            rows(TimelineGroup.Day, oldestFirst = true).take(2).map {
                it.label
            },
        )
    }

    @Test
    fun `the timeline keeps day headers with today and plain rows have none`() {
        val days = headers(TimelineGroup.Timeline)
        assertEquals(DayLabel.Today, days[0].label)
        assertEquals(5, days.size)
        assertNull(days[2].total)
        assertEquals(emptyList(), headers(TimelineGroup.Plain))
        assertEquals(emptyList(), headers(TimelineGroup.Month))
    }

    @Test
    fun `tapping summaries steps month to week to day to plain rows and back undoes one step`() {
        val start = HistoryFilter(includeTagIds = listOf(1))
        assertEquals(TimelineGroup.Month, start.timelineGroup(HistoryGroup.Month))

        val month = start.drillInto(TimelineGroup.Month, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
        assertEquals(Period.Month, month.period)
        assertEquals(TimelineGroup.Week, month.timelineGroup(HistoryGroup.Month))
        assertEquals(listOf(1L), month.includeTagIds)

        val week = month.drillInto(TimelineGroup.Week, LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15))
        assertEquals(Period.Week, week.period)
        assertEquals(TimelineGroup.Day, week.timelineGroup(HistoryGroup.Month))

        val day = week.drillInto(TimelineGroup.Day, SAT, SAT).copy(excludeTagIds = listOf(3))
        assertEquals(Period.Day, day.period)
        assertEquals(TimelineGroup.Plain, day.timelineGroup(HistoryGroup.Month))

        val back = requireNotNull(day.drillBack())
        assertEquals(Period.Week, back.period)
        assertEquals(LocalDate.of(2026, 11, 9), back.from)
        assertEquals(TimelineGroup.Day, back.timelineGroup(HistoryGroup.Month))
        assertEquals(listOf(3L), back.excludeTagIds)

        val chipRemoved = back.without(ActiveFilter.Dates(back.period, back.from, back.to))
        assertEquals(Period.Month, chipRemoved.period)
        assertEquals(TimelineGroup.Week, chipRemoved.timelineGroup(HistoryGroup.Month))
        val top = requireNotNull(chipRemoved.drillBack())
        assertEquals(Period.All, top.period)
        assertEquals(TimelineGroup.Month, top.timelineGroup(HistoryGroup.Month))
        assertNull(top.drillBack())
    }

    @Test
    fun `a day header in the timeline filters to that day`() {
        val day = HistoryFilter().drillInto(TimelineGroup.Timeline, SAT, SAT)
        assertEquals(Period.Day, day.period)
        assertEquals(TimelineGroup.Plain, day.timelineGroup(HistoryGroup.None))
        assertEquals(TimelineGroup.Timeline, requireNotNull(day.drillBack()).timelineGroup(HistoryGroup.None))
    }

    @Test
    fun `a manual period or reset ends the drill and amount sorts stay plain`() {
        val drilled = HistoryFilter().drillInto(TimelineGroup.Month, SAT.withDayOfMonth(1), SAT.withDayOfMonth(30))
        assertNull(drilled.withPeriod(Period.ThisMonth).drillBack())
        assertEquals(TimelineGroup.Week, drilled.withPeriod(Period.ThisMonth).timelineGroup(HistoryGroup.Week))
        assertNull(drilled.reset().drillBack())
        assertEquals(
            TimelineGroup.Plain,
            drilled.copy(sort = ExpenseSort.HighestAmount).timelineGroup(HistoryGroup.Week),
        )
    }

    @Test
    fun `only summary grouping adds a removable grouped chip`() {
        val tags = emptyMap<Long, com.wineff.akonmoney.domain.model.Tag>()
        listOf(TimelineGroup.Month, TimelineGroup.Week, TimelineGroup.Day).forEach { group ->
            assertEquals(listOf(ActiveFilter.Grouped(group)), activeFilters(HistoryFilter(), tags, PESO, group))
        }
        assertEquals(emptyList(), activeFilters(HistoryFilter(), tags, PESO, TimelineGroup.Timeline))
        assertEquals(emptyList(), activeFilters(HistoryFilter(), tags, PESO, TimelineGroup.Plain))
        assertEquals(
            "Nov 9 – 15",
            weekLabel(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15), SAT, Locale.US),
        )
        assertEquals(
            "Dec 28, 2026 – Jan 3, 2027",
            weekLabel(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 3), SAT, Locale.US),
        )
    }

    @Test
    fun `the summary card totals the filtered spending and counts every expense`() {
        val card = timelineSummary(SUMMARY_LIST, PESO)
        assertEquals("₱4,040", card.total)
        assertEquals(5, card.count)
    }
}
