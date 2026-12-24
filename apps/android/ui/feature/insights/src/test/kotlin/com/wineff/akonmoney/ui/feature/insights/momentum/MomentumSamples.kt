package com.wineff.akonmoney.ui.feature.insights.momentum

import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.MomentumBin
import com.wineff.akonmoney.domain.report.MomentumCategoryAverage
import com.wineff.akonmoney.domain.report.MomentumDay
import com.wineff.akonmoney.domain.report.MomentumOtherBuy
import com.wineff.akonmoney.domain.report.MomentumPurchase
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MomentumRules
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ui.feature.insights.compare.EATING_OUT
import java.time.LocalDate

val MOMENTUM_TODAY: LocalDate = LocalDate.parse("2026-11-14")
val GADGETS = Tag(31, "Gadgets", "#5856D6", "Shopping", false)
val APPLIANCES = Tag(32, "Appliances", "#30B0C7", "Home", false)
val HEALTH = Tag(33, "Health", "#007AFF", "Health", false)
val SHOPPING = Tag(34, "Shopping", "#FF9500", "Shopping", false)
val CLOTHES = Tag(35, "Clothes", "#AF52DE", "Shopping", false)
val RENT = Tag(36, "Rent", "#8E8E93", "Bills", false)
val SAVINGS = Tag(37, "Savings", "#34C759", "Banking", true)
val MOMENTUM_TAGS = listOf(GADGETS, APPLIANCES, HEALTH, SHOPPING, CLOTHES, RENT, EATING_OUT, SAVINGS)

val MOMENTUM_RULES = MomentumRules(
    floorMinor = 200_000L,
    topPercent = 10.0,
    busierAt = 1.15,
    quieterAt = 0.85,
    minCounted = 4,
    windowDays = 7,
)

private const val NORMAL_WEEK = 612_000L
private const val NORMAL_DAY = 87_429L

private fun day(text: String): LocalDate = LocalDate.parse(text)

private fun window(start: LocalDate, totals: List<Long>, others: Map<Int, Long> = emptyMap()) =
    totals.mapIndexed { index, total ->
        val date = start.plusDays(index.toLong())
        MomentumDay(date, total, others[index] ?: 0L, future = date.isAfter(MOMENTUM_TODAY))
    }

private fun purchase(
    id: Long,
    date: String,
    amountMinor: Long,
    tag: Tag,
    ratio: Double,
    before: List<Long>,
    after: List<Long>,
    others: List<MomentumOtherBuy> = emptyList(),
    tags: List<String> = listOf(tag.name),
    daysElapsed: Int = MOMENTUM_RULES.windowDays,
): MomentumPurchase {
    val bought = day(date)
    val otherDays = others.associate { (it.date.toEpochDay() - bought.toEpochDay() - 1).toInt() to it.amountMinor }
    return MomentumPurchase(
        id = id,
        date = bought,
        amountMinor = amountMinor,
        tagId = tag.id,
        category = tag.name,
        color = tag.color,
        tags = tags,
        beforeTotalMinor = before.sumOf { it },
        afterTotalMinor = after.sumOf { it },
        baselineWeekMinor = NORMAL_WEEK,
        ratio = ratio,
        stillCounting = daysElapsed < MOMENTUM_RULES.windowDays,
        daysElapsed = daysElapsed,
        before = window(bought.minusDays(MOMENTUM_RULES.windowDays.toLong()), before),
        after = window(bought.plusDays(1), after, otherDays),
        others = others,
        othersTotalMinor = others.sumOf { it.amountMinor },
    )
}

private val EATING_OUT_BUY =
    MomentumOtherBuy(502, day("2026-11-02"), 252_000L, EATING_OUT.id, EATING_OUT.name, EATING_OUT.color)

val MOMENTUM_EVENTS =
    listOf(
        purchase(
            501,
            "2026-11-12",
            1_249_900L,
            GADGETS,
            0.0,
            listOf(52_000L, 91_000L, 40_000L, 120_000L, 66_000L, 30_000L, 75_000L),
            listOf(48_000L, 133_000L, 0L, 0L, 0L, 0L, 0L),
            daysElapsed = 2,
        ),
        purchase(
            502,
            "2026-11-02",
            252_000L,
            EATING_OUT,
            0.51,
            listOf(70_000L, 140_000L, 65_000L, 90_000L, 50_000L, 81_000L, 92_000L),
            listOf(30_000L, 55_000L, 41_000L, 70_000L, 22_000L, 38_000L, 55_000L),
        ),
        purchase(
            503,
            "2026-10-28",
            425_000L,
            APPLIANCES,
            1.42,
            listOf(60_000L, 75_000L, 44_000L, 51_000L, 87_000L, 49_000L, 52_000L),
            listOf(120_000L, 90_000L, 140_000L, 88_000L, 160_000L, 101_000L, 170_000L),
            others = listOf(EATING_OUT_BUY),
        ),
        purchase(
            504,
            "2026-10-03",
            310_000L,
            HEALTH,
            1.62,
            listOf(91_000L, 60_000L, 48_000L, 77_000L, 52_000L, 83_000L, 64_000L),
            listOf(150_000L, 180_000L, 95_000L, 140_000L, 130_000L, 120_000L, 176_000L),
        ),
        purchase(
            505,
            "2026-09-10",
            280_000L,
            SHOPPING,
            1.31,
            listOf(77_000L, 59_000L, 88_000L, 66_000L, 70_000L, 92_000L, 61_000L),
            listOf(130_000L, 110_000L, 99_000L, 118_000L, 121_000L, 105_000L, 119_000L),
        ),
        purchase(
            506,
            "2026-08-20",
            215_000L,
            CLOTHES,
            1.18,
            listOf(81_000L, 72_000L, 93_000L, 55_000L, 69_000L, 88_000L, 74_000L),
            listOf(101_000L, 98_000L, 115_000L, 99_000L, 102_000L, 97_000L, 110_000L),
        ),
        purchase(
            507,
            "2026-07-04",
            600_000L,
            GADGETS,
            1.80,
            listOf(66_000L, 71_000L, 58_000L, 90_000L, 77_000L, 62_000L, 80_000L),
            listOf(170_000L, 150_000L, 160_000L, 140_000L, 180_000L, 155_000L, 147_000L),
            tags = listOf(GADGETS.name, "Birthday gifts"),
        ),
    )

val MOMENTUM_BINS =
    listOf(
        MomentumBin(null, 0.5, 0),
        MomentumBin(0.5, 0.8, 1),
        MomentumBin(0.8, 1.0, 0),
        MomentumBin(1.0, 1.5, 3),
        MomentumBin(1.5, 2.0, 2),
        MomentumBin(2.0, null, 0),
    )

val MOMENTUM_CATEGORIES =
    listOf(
        MomentumCategoryAverage(GADGETS.id, GADGETS.name, GADGETS.color, 1, 1.80),
        MomentumCategoryAverage(HEALTH.id, HEALTH.name, HEALTH.color, 1, 1.62),
        MomentumCategoryAverage(APPLIANCES.id, APPLIANCES.name, APPLIANCES.color, 1, 1.42),
        MomentumCategoryAverage(SHOPPING.id, SHOPPING.name, SHOPPING.color, 1, 1.31),
        MomentumCategoryAverage(CLOTHES.id, CLOTHES.name, CLOTHES.color, 1, 1.18),
        MomentumCategoryAverage(EATING_OUT.id, EATING_OUT.name, EATING_OUT.color, 1, 0.51),
    )

val EMPTY_MOMENTUM =
    MomentumReport(
        rules = MOMENTUM_RULES,
        verdict = MomentumVerdict.NotEnough,
        averageRatio = 0.0,
        changePct = 0.0,
        thresholdMinor = 200_000L,
        autoThresholdMinor = 200_000L,
        normalWeekMinor = 0L,
        normalDayMinor = 0L,
        transactionCount = 0,
        countedCount = 0,
        stillCountingCount = 0,
        events = emptyList(),
        bins = emptyList(),
        byCategory = emptyList(),
    )

val SAMPLE_MOMENTUM =
    MomentumReport(
        rules = MOMENTUM_RULES,
        verdict = MomentumVerdict.Busier,
        averageRatio = 1.3067,
        changePct = 30.67,
        thresholdMinor = 200_000L,
        autoThresholdMinor = 200_000L,
        normalWeekMinor = NORMAL_WEEK,
        normalDayMinor = NORMAL_DAY,
        transactionCount = 180,
        countedCount = 6,
        stillCountingCount = 1,
        events = MOMENTUM_EVENTS,
        bins = MOMENTUM_BINS,
        byCategory = MOMENTUM_CATEGORIES,
    )

val NO_BIG_MOMENTUM = EMPTY_MOMENTUM.copy(transactionCount = 42, normalWeekMinor = 98_000L, normalDayMinor = 14_000L)

val NOT_ENOUGH_MOMENTUM =
    SAMPLE_MOMENTUM.copy(
        verdict = MomentumVerdict.NotEnough,
        averageRatio = 0.0,
        changePct = 0.0,
        countedCount = 2,
        stillCountingCount = 1,
        events = MOMENTUM_EVENTS.take(3),
        bins = MOMENTUM_BINS.map { it.copy(count = 0) },
        byCategory = emptyList(),
    )

val ONLY_COUNTING_MOMENTUM =
    NOT_ENOUGH_MOMENTUM.copy(
        countedCount = 0,
        stillCountingCount = 1,
        events = MOMENTUM_EVENTS.take(1),
        bins = MOMENTUM_BINS.map { it.copy(count = 0) },
    )
