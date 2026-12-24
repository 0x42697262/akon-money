package com.wineff.akonmoney.ui.feature.insights.impulse

import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseMonth
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.report.ImpulseRules
import com.wineff.akonmoney.domain.report.ImpulseTag
import com.wineff.akonmoney.domain.report.ImpulseTimeCell
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.domain.report.ImpulseWeekdayTotal
import com.wineff.akonmoney.ui.feature.insights.compare.COFFEE
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import com.wineff.akonmoney.ui.feature.insights.compare.SNACKS
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

val IMPULSE_TODAY: LocalDate = LocalDate.parse("2026-11-14")
val FUN = Tag(41, "Fun", "#AF52DE", "Leisure", false)
val GROCERY = Tag(42, "Grocery", "#30B0C7", "Food", false)
val RENT_BILL = Tag(43, "Rent", "#8E8E93", "Bills", false)
val SAVINGS_MOVE = Tag(44, "Savings", "#34C759", "Banking", true)
val IMPULSE_TAGS = listOf(COFFEE, SNACKS, EATING_OUT, FUN, GROCERY, RENT_BILL, SAVINGS_MOVE)
val DEFAULT_TAG_IDS = listOf(COFFEE.id, SNACKS.id, EATING_OUT.id, FUN.id)

val IMPULSE_RULES = ImpulseRules(
    percentile = 35.0,
    stepMinor = 5_000L,
    floorMinor = 5_000L,
    capMinor = 100_000L,
    fallbackMinor = 10_000L,
    flatBandPts = 1.0,
    dayPartEndHours = listOf(6, 12, 18),
)

private val SMALLS = listOf(17, 16, 14, 21, 20, 15, 18, 19, 19, 18, 21, 18, 20)
private val PURCHASES = listOf(46, 45, 46, 50, 50, 45, 50, 49, 50, 48, 52, 46, 49)
private val FIRST_MONTH: YearMonth = YearMonth.of(2025, 11)

private const val EXTRA_MINOR = 9_513L
private const val PERCENT = 100.0

val IMPULSE_MONTHS: List<ImpulseMonth> = SMALLS.indices.map { index ->
    ImpulseMonth(
        month = FIRST_MONTH.plusMonths(index.toLong()),
        smallCount = SMALLS[index],
        purchaseCount = PURCHASES[index],
        smallTotalMinor = SMALLS[index] * EXTRA_MINOR,
        ratePct = SMALLS[index] * PERCENT / PURCHASES[index],
    )
}

private val WEEKDAY_COUNTS = listOf(36, 35, 38, 34, 37, 27, 29)
private val HEAT_COUNTS =
    listOf(
        listOf(0, 20, 9, 6),
        listOf(0, 21, 9, 5),
        listOf(0, 25, 8, 5),
        listOf(0, 20, 10, 4),
        listOf(1, 19, 10, 7),
        listOf(0, 11, 9, 5),
        listOf(0, 13, 9, 7),
    )

val SAMPLE_IMPULSE = ImpulseReport(
    rules = IMPULSE_RULES,
    thresholdMinor = 15_000L,
    autoThresholdMinor = 15_000L,
    tagIds = DEFAULT_TAG_IDS,
    defaultTagIds = DEFAULT_TAG_IDS,
    usesDefaultTags = true,
    historyCount = 2_104,
    transactionCount = 637,
    current = IMPULSE_MONTHS.last(),
    previous = IMPULSE_MONTHS[IMPULSE_MONTHS.size - 2],
    trend = ImpulseTrend.Up,
    trendDeltaPts = 1.69,
    trendPoints = 2,
    averageMinor = 9_513L,
    topTags =
    listOf(
        ImpulseTag(COFFEE.id, COFFEE.name, COFFEE.color, 10, 116_960L),
        ImpulseTag(SNACKS.id, SNACKS.name, SNACKS.color, 6, 28_800L),
        ImpulseTag(EATING_OUT.id, EATING_OUT.name, EATING_OUT.color, 4, 44_500L),
    ),
    months = IMPULSE_MONTHS,
    weekdays = DayOfWeek.entries.mapIndexed { index, day ->
        ImpulseWeekdayTotal(day, WEEKDAY_COUNTS[index], WEEKDAY_COUNTS[index] * EXTRA_MINOR)
    },
    heat = DayOfWeek.entries.flatMapIndexed { row, day ->
        ImpulseDayPart.entries.mapIndexed { column, part ->
            val count = HEAT_COUNTS[row][column]
            ImpulseTimeCell(day, part, count, count * EXTRA_MINOR)
        }
    },
    periodCount = 236,
    periodTotalMinor = 236 * EXTRA_MINOR,
    untimedCount = 3,
)

val EMPTY_IMPULSE = SAMPLE_IMPULSE.copy(
    tagIds = emptyList(),
    defaultTagIds = emptyList(),
    historyCount = 0,
    transactionCount = 0,
    current = null,
    previous = null,
    trend = ImpulseTrend.NoEarlier,
    trendDeltaPts = 0.0,
    trendPoints = 0,
    averageMinor = 0L,
    topTags = emptyList(),
    months = emptyList(),
    weekdays = emptyList(),
    heat = emptyList(),
    periodCount = 0,
    periodTotalMinor = 0L,
    untimedCount = 0,
)

val NO_PERIOD_IMPULSE = EMPTY_IMPULSE.copy(historyCount = 2_104, tagIds = DEFAULT_TAG_IDS)
