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

private val SUMMARIES =
    listOf(
        DaySummary(SAT, 18_900, 1, 0),
        DaySummary(SAT.minusDays(2), 25_200, 1, 0),
        DaySummary(SAT.minusDays(5), 0, 0, 1, transferMinor = 500_000),
        DaySummary(SAT.minusDays(6), 349_900, 1, 0),
        DaySummary(LocalDate.of(2026, 10, 30), 10_000, 1, 0),
    ).associateBy { it.date }

private fun headers(group: TimelineGroup, weekStart: WeekStart = WeekStart.Monday): List<TimelineEntry.Day> =
    timelineEntries(ITEMS, group, SUMMARIES, SAT, PESO, weekStart, Locale.US).filterIsInstance<TimelineEntry.Day>()

class HistoryGroupingTest {
    @Test
    fun `week groups follow week start and total only spending`() {
        val monday = headers(TimelineGroup.Week)
        assertEquals(
            listOf(
                LocalDate.of(2026, 11, 9) to LocalDate.of(2026, 11, 15),
                LocalDate.of(2026, 11, 2) to LocalDate.of(2026, 11, 8),
                LocalDate.of(2026, 10, 26) to LocalDate.of(2026, 11, 1),
            ),
            monday.map { it.date to it.to },
        )
        assertEquals(
            listOf("Nov 9 – 15", "Nov 2 – 8", "Oct 26 – Nov 1"),
            monday.map {
                (it.label as DayLabel.Date).text
            },
        )
        assertEquals("₱441", monday[0].total)
        assertEquals("₱3,499", monday[1].total)

        val sunday = headers(TimelineGroup.Week, WeekStart.Sunday)
        assertEquals(LocalDate.of(2026, 11, 8) to LocalDate.of(2026, 11, 14), sunday[0].date to sunday[0].to)
        assertEquals("₱3,940", sunday[0].total)
    }

    @Test
    fun `month groups use the full month name and total only spending`() {
        val months = headers(TimelineGroup.Month)
        assertEquals(listOf("November 2026", "October 2026"), months.map { (it.label as DayLabel.Date).text })
        assertEquals(LocalDate.of(2026, 11, 30), months[0].to)
        assertEquals("₱3,940", months[0].total)
        assertEquals(TimelineGroup.Month, months[0].kind)
    }

    @Test
    fun `day groups keep today and yesterday and none drops the headers`() {
        val days = headers(TimelineGroup.Day)
        assertEquals(DayLabel.Today, days[0].label)
        assertEquals(5, days.size)
        assertNull(days[2].total)
        assertEquals(emptyList(), headers(TimelineGroup.None))
    }

    @Test
    fun `tapping headers steps month to week to day to plain rows and back undoes one step`() {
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
        assertEquals(TimelineGroup.None, day.timelineGroup(HistoryGroup.Month))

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
    fun `a manual period or reset ends the drill and amount sorts stay plain`() {
        val drilled = HistoryFilter().drillInto(TimelineGroup.Month, SAT.withDayOfMonth(1), SAT.withDayOfMonth(30))
        assertNull(drilled.withPeriod(Period.ThisMonth).drillBack())
        assertEquals(TimelineGroup.Week, drilled.withPeriod(Period.ThisMonth).timelineGroup(HistoryGroup.Week))
        assertNull(drilled.reset().drillBack())
        assertEquals(
            TimelineGroup.None,
            drilled.copy(sort = ExpenseSort.HighestAmount).timelineGroup(HistoryGroup.Week),
        )
    }

    @Test
    fun `week and month grouping add a removable grouped chip`() {
        val tags = emptyMap<Long, com.wineff.akonmoney.domain.model.Tag>()
        assertEquals(
            listOf(ActiveFilter.Grouped(TimelineGroup.Week)),
            activeFilters(HistoryFilter(), tags, PESO, TimelineGroup.Week),
        )
        assertEquals(emptyList(), activeFilters(HistoryFilter(), tags, PESO, TimelineGroup.Day))
        assertEquals(emptyList(), activeFilters(HistoryFilter(), tags, PESO, TimelineGroup.None))
        assertEquals(
            "Nov 9 – 15",
            weekLabel(LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15), SAT, Locale.US),
        )
        assertEquals(
            "Dec 28, 2026 – Jan 3, 2027",
            weekLabel(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 3), SAT, Locale.US),
        )
    }
}
