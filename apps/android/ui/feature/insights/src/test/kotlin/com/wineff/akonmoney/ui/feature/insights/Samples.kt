package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.Baseline
import com.wineff.akonmoney.domain.report.Bucket
import com.wineff.akonmoney.domain.report.CategoryComparison
import com.wineff.akonmoney.domain.report.Consistency
import com.wineff.akonmoney.domain.report.DailyPoint
import com.wineff.akonmoney.domain.report.DayTotal
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillTag
import com.wineff.akonmoney.domain.report.Gap
import com.wineff.akonmoney.domain.report.GroupTotal
import com.wineff.akonmoney.domain.report.Growth
import com.wineff.akonmoney.domain.report.Highlight
import com.wineff.akonmoney.domain.report.MonthChange
import com.wineff.akonmoney.domain.report.MonthValue
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.StackedMonthly
import com.wineff.akonmoney.domain.report.Streak
import com.wineff.akonmoney.domain.report.TierBucket
import com.wineff.akonmoney.domain.report.TopTransaction
import java.time.LocalDate
import java.time.YearMonth

val FOOD_TAG = Tag(0, "Daily Food", "#F59E0B", "Food", false)
val GROCERY_TAG = Tag(1, "Grocery", "#22C55E", "Food", false)
val RENT_TAG = Tag(10, "Rent", "#3B82F6", "Bills", false)
val SAMPLE_TAGS = listOf(FOOD_TAG, GROCERY_TAG, RENT_TAG)

fun sampleOverview(from: LocalDate, to: LocalDate): Overview = Overview(
    from = from,
    to = to,
    days = 14,
    totalMinor = 1_842_000,
    perDayMinor = 131_571,
    count = 41,
    categories =
    listOf(
        CategoryComparison("Food", "#F59E0B", 721_000, 39.1, 546_200, 32.0),
        CategoryComparison("Bills", "#3B82F6", 540_000, 29.3, 529_400, 2.0),
        CategoryComparison("Shopping", "#A855F7", 213_000, 11.6, 239_300, -11.0),
        CategoryComparison("Travel", "#06B6D4", 90_000, 4.9, 0, null),
    ),
    highlights =
    listOf(
        Highlight.CategoryAbove("Food", 32.0, 721_000),
        Highlight.BiggestDay(LocalDate.parse("2026-11-03"), 411_200, 3),
        Highlight.CategoryBelow("Health", -24.4, 112_000),
    ),
)

private fun bucket(key: String, totalMinor: Long) = Bucket(key, totalMinor, 10, 8, totalMinor / 10, totalMinor / 8)

fun sampleReport(): AnalyticsReport = AnalyticsReport(
    baseline = Baseline(1_842_000, 1_842_000, 41, 14, 12, 44_930, 153_500, 131_570, 18_900),
    monthly =
    listOf(
        bucket("2026-06", 3_010_000),
        bucket("2026-07", 3_340_000),
        bucket("2026-08", 2_990_000),
        bucket("2026-09", 3_695_000),
        bucket("2026-10", 3_420_000),
        bucket("2026-11", 1_842_000),
    ),
    weekdays =
    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        .zip(listOf(210_000L, 160_000L, 175_000L, 150_000L, 260_000L, 390_000L, 230_000L))
        .map { (day, total) -> bucket(day, total) },
    monthChange = MonthChange(-275_000, -7.4),
    categoryTotals =
    listOf(
        GroupTotal("Food", 721_000, 22, 39.1, 32_770, "#F59E0B"),
        GroupTotal("Bills", 540_000, 4, 29.3, 135_000, "#3B82F6"),
    ),
    tagTotals =
    listOf(
        GroupTotal("Daily Food", 402_000, 15, 21.8, 26_800, "#F59E0B"),
        GroupTotal("Grocery", 319_000, 7, 17.3, 45_570, "#22C55E"),
    ),
    stackedByCategory = StackedMonthly(emptyList(), emptyList(), emptyMap(), emptyMap()),
    stackedByTag = StackedMonthly(emptyList(), emptyList(), emptyMap(), emptyMap()),
    tiers =
    listOf(
        TierBucket("Micro", 0, 0, 0.0),
        TierBucket("Small", 120_000, 18, 6.5),
        TierBucket("Medium", 530_000, 15, 28.8),
        TierBucket("Large", 410_000, 5, 22.3),
        TierBucket("Major", 782_000, 3, 42.4),
    ),
    streaks = listOf(Streak(5, "2026-11-01", "2026-11-05"), Streak(9, "2026-10-12", "2026-10-20")),
    gaps = listOf(Gap(3, "2026-11-06", "2026-11-08")),
    topDays = listOf(DayTotal("2026-11-03", 411_200, 3), DayTotal("2026-11-10", 220_000, 2)),
    topTransactions = listOf(TopTransaction(2_801, "2026-11-03", 320_000, "Rent", "#3B82F6")),
    dailyPoints =
    (1..14).map { day ->
        DailyPoint("2026-11-%02d".format(day), (day * 137 % 2_000) * 100L, 90_000L + day * 1_000, 110_000)
    },
    monthCount = 6,
    hasEnoughHistory = true,
    consistency = listOf(Consistency("Daily Food", 100.0, 410_000, 410_000, 0.12, 2_460_000, "#F59E0B")),
    growth = listOf(Growth("Daily Food", 390_000, 430_000, 10.3, 8_000, 2_460_000, "#F59E0B")),
)

fun sampleExpense(id: Long, day: String, minor: Long, note: String, tag: Tag?, time: String = "12:00:00"): Expense =
    Expense(
        id = id,
        amountMinor = minor,
        currency = PHP,
        mainAmountMinor = minor,
        mainCurrency = PHP,
        exchangeRate = "1",
        rateSource = RateOrigin.Same,
        rateDate = null,
        notes = note,
        spentAt = "${day}T$time+08:00",
        spentOn = LocalDate.parse(day),
        createdAt = "${day}T$time+08:00",
        updatedAt = "${day}T$time+08:00",
        tags = listOfNotNull(tag),
        amountDisplay = "₱$minor",
        mainAmountDisplay = "₱$minor",
    )

fun sampleDrill(from: LocalDate, to: LocalDate): DrillDown = DrillDown(
    from = from,
    to = to,
    totalMinor = 721_000,
    count = 3,
    avgPerTxMinor = 32_800,
    sharePct = 39.1,
    baselineMinor = 546_200,
    changePct = 32.0,
    months =
    (11L downTo 0L).map { back ->
        val month = YearMonth.from(to).minusMonths(back)
        MonthValue(month, if (back == 0L) 721_000 else 500_000 + back * 12_000)
    },
    tags = listOf(DrillTag(0, "Daily Food", "#F59E0B", 402_000, 2), DrillTag(1, "Grocery", "#22C55E", 237_000, 1)),
    expenses =
    listOf(
        sampleExpense(3, "2026-11-14", 18_900, "Jollibee lunch", FOOD_TAG, "12:20:00"),
        sampleExpense(2, "2026-11-13", 112_875, "SM Supermarket", GROCERY_TAG, "18:42:00"),
        sampleExpense(1, "2026-11-13", 9_500, "Lunch, carinderia", FOOD_TAG, "12:05:00"),
    ),
)
