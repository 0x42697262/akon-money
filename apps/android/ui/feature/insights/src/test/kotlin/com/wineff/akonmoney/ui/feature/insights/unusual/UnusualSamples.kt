package com.wineff.akonmoney.ui.feature.insights.unusual

import com.wineff.akonmoney.domain.report.ActivePeriod
import com.wineff.akonmoney.domain.report.ReturnLane
import com.wineff.akonmoney.domain.report.ReturnMark
import com.wineff.akonmoney.domain.report.SpendingSpike
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualExpense
import com.wineff.akonmoney.domain.report.UnusualHeatCell
import com.wineff.akonmoney.domain.report.UnusualRate
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.GIFTS
import com.wineff.akonmoney.ui.feature.insights.compare.GRAB
import com.wineff.akonmoney.ui.feature.insights.compare.GROCERIES
import com.wineff.akonmoney.ui.feature.insights.compare.INTERNET
import com.wineff.akonmoney.ui.feature.insights.compare.SNACKS
import java.time.LocalDate
import java.time.YearMonth

val UNUSUAL_TODAY: LocalDate = LocalDate.parse("2026-11-14")
val UNUSUAL_TAGS = listOf(COFFEE, SNACKS, EATING_OUT, GRAB, GROCERIES, INTERNET, GIFTS)

private fun day(text: String) = LocalDate.parse(text)

private fun expense(
    id: Long,
    date: String,
    amount: Double,
    tag: String,
    color: String,
    severity: UnusualSeverity,
    median: Double,
    multiple: Double?,
    note: String,
) = UnusualExpense(id, day(date), amount, tag, color, 0.0, severity, median, multiple, note)

private val OLDER =
    (1..5).map { index ->
        expense(
            110L + index,
            "2026-0" + (8 - index / 3) + "-1" + index,
            300.0 + index,
            SNACKS.name,
            SNACKS.color,
            UnusualSeverity.Notable,
            120.0,
            2.5,
            "",
        )
    }

val SAMPLE_EXPENSES =
    listOf(
        expense(
            101,
            "2026-11-12",
            2_520.0,
            EATING_OUT.name,
            EATING_OUT.color,
            UnusualSeverity.Extreme,
            600.0,
            4.2,
            "Anniversary dinner at the rooftop place downtown",
        ),
        expense(
            102,
            "2026-11-08",
            1_250.0,
            GRAB.name,
            GRAB.color,
            UnusualSeverity.Unusual,
            180.0,
            6.944,
            "Airport ride",
        ),
        expense(103, "2026-11-02", 480.0, COFFEE.name, COFFEE.color, UnusualSeverity.Notable, 150.0, 3.2, ""),
        expense(
            104,
            "2026-10-21",
            12_345_678.9,
            GIFTS.name,
            GIFTS.color,
            UnusualSeverity.Unusual,
            1_500.0,
            8.23,
            "Lola's 80th birthday",
        ),
        expense(
            105,
            "2026-10-03",
            3_600.0,
            GROCERIES.name,
            GROCERIES.color,
            UnusualSeverity.Notable,
            2_300.0,
            1.57,
            "",
        ),
        expense(106, "2026-09-15", 900.0, "Uncategorized", "#8E8E93", UnusualSeverity.Notable, 0.0, null, "Cash"),
    ) + OLDER

val SAMPLE_SPIKES =
    listOf(
        SpendingSpike(
            101,
            day("2026-11-12"),
            2_520.0,
            EATING_OUT.name,
            EATING_OUT.color,
            620.0,
            700.0,
            2,
            4.06,
            3.6,
            SpikeKind.Spike,
            "Anniversary dinner at the rooftop place downtown",
        ),
        SpendingSpike(
            202,
            day("2026-11-05"),
            1_530.0,
            GIFTS.name,
            GIFTS.color,
            300.0,
            0.0,
            72,
            5.1,
            null,
            SpikeKind.FreshSpike,
            "",
        ),
        SpendingSpike(
            203,
            day("2026-10-28"),
            1_799.0,
            INTERNET.name,
            INTERNET.color,
            1_799.0,
            0.0,
            45,
            1.0,
            null,
            SpikeKind.FreshReturn,
            "Fiber plan back on",
        ),
        SpendingSpike(
            204,
            day("2026-10-02"),
            530.0,
            GRAB.name,
            GRAB.color,
            160.0,
            170.0,
            1,
            3.31,
            3.1,
            SpikeKind.Spike,
            "",
        ),
    )

val SAMPLE_MONTHS: List<YearMonth> = (5L downTo 0L).map { YearMonth.parse("2026-11").minusMonths(it) }

private val HEAT_COUNTS =
    mapOf(
        EATING_OUT.name to listOf(0, 1, 0, 2, 1, 1),
        GRAB.name to listOf(1, 0, 0, 0, 1, 1),
        COFFEE.name to listOf(0, 0, 1, 0, 0, 1),
        GIFTS.name to listOf(0, 0, 0, 0, 1, 0),
        SNACKS.name to listOf(1, 2, 2, 0, 0, 0),
    )

val SAMPLE_UNUSUAL =
    UnusualSpending(
        transactionCount = 420,
        expenses = SAMPLE_EXPENSES,
        rates =
        SAMPLE_MONTHS.zip(listOf(2.0, 3.5, 4.1, 2.8, 6.25, 7.5)).map { (month, rate) ->
            UnusualRate(month, (rate * 2).toLong(), 40, rate)
        },
        baselinePct = 5.0,
        heatMonths = SAMPLE_MONTHS,
        heatCategories = HEAT_COUNTS.keys.toList(),
        heat =
        HEAT_COUNTS.flatMap { (name, counts) ->
            SAMPLE_MONTHS.zip(counts).map { (month, count) -> UnusualHeatCell(name, month, count.toLong()) }
        },
        spikes = SAMPLE_SPIKES,
        returns =
        listOf(
            ReturnLane(
                GIFTS.name,
                GIFTS.color,
                listOf(
                    ActivePeriod(day("2026-01-04"), day("2026-03-20")),
                    ActivePeriod(day("2026-06-01"), day("2026-08-24")),
                    ActivePeriod(day("2026-11-05"), day("2026-11-05")),
                ),
                listOf(ReturnMark(day("2026-06-01"), 73), ReturnMark(day("2026-11-05"), 72)),
            ),
            ReturnLane(
                INTERNET.name,
                INTERNET.color,
                listOf(
                    ActivePeriod(day("2026-01-10"), day("2026-09-13")),
                    ActivePeriod(day("2026-10-28"), day("2026-11-10")),
                ),
                listOf(ReturnMark(day("2026-10-28"), 45)),
            ),
        ),
        first = day("2026-01-02"),
        last = day("2026-11-14"),
    )
