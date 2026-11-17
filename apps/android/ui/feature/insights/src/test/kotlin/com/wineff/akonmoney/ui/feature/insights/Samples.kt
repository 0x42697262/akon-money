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
    total = 18_420.0,
    count = 41,
    categories =
    listOf(
        CategoryComparison("Food", "#F59E0B", 7_210.0, 39.1, 5_462.0, 32.0),
        CategoryComparison("Bills", "#3B82F6", 5_400.0, 29.3, 5_294.0, 2.0),
        CategoryComparison("Shopping", "#A855F7", 2_130.0, 11.6, 2_393.0, -11.0),
        CategoryComparison("Travel", "#06B6D4", 900.0, 4.9, 0.0, null),
    ),
    highlights =
    listOf(
        Highlight.CategoryAbove("Food", 32.0, 7_210.0),
        Highlight.BiggestDay(LocalDate.parse("2026-11-03"), 4_112.0, 3),
        Highlight.CategoryBelow("Health", -24.4, 1_120.0),
    ),
)

private fun bucket(key: String, total: Double) = Bucket(key, total, 10, 8, total / 10, total / 8)

fun sampleReport(): AnalyticsReport = AnalyticsReport(
    baseline = Baseline(18_420.0, 18_420.0, 41, 14, 12, 449.3, 1_535.0, 1_315.7, 189.0),
    monthly =
    listOf(
        bucket("2026-06", 30_100.0),
        bucket("2026-07", 33_400.0),
        bucket("2026-08", 29_900.0),
        bucket("2026-09", 36_950.0),
        bucket("2026-10", 34_200.0),
        bucket("2026-11", 18_420.0),
    ),
    weekdays =
    listOf("Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday")
        .zip(listOf(2_100.0, 1_600.0, 1_750.0, 1_500.0, 2_600.0, 3_900.0, 2_300.0))
        .map { (day, total) -> bucket(day, total) },
    monthChange = MonthChange(-2_750.0, -7.4),
    categoryTotals =
    listOf(
        GroupTotal("Food", 7_210.0, 22, 39.1, 327.7, "#F59E0B"),
        GroupTotal("Bills", 5_400.0, 4, 29.3, 1_350.0, "#3B82F6"),
    ),
    tagTotals =
    listOf(
        GroupTotal("Daily Food", 4_020.0, 15, 21.8, 268.0, "#F59E0B"),
        GroupTotal("Grocery", 3_190.0, 7, 17.3, 455.7, "#22C55E"),
    ),
    stackedByCategory = StackedMonthly(emptyList(), emptyList(), emptyMap(), emptyMap()),
    stackedByTag = StackedMonthly(emptyList(), emptyList(), emptyMap(), emptyMap()),
    tiers =
    listOf(
        TierBucket("Micro", 0.0, 0, 0.0),
        TierBucket("Small", 1_200.0, 18, 6.5),
        TierBucket("Medium", 5_300.0, 15, 28.8),
        TierBucket("Large", 4_100.0, 5, 22.3),
        TierBucket("Major", 7_820.0, 3, 42.4),
    ),
    streaks = listOf(Streak(5, "2026-11-01", "2026-11-05"), Streak(9, "2026-10-12", "2026-10-20")),
    gaps = listOf(Gap(3, "2026-11-06", "2026-11-08")),
    topDays = listOf(DayTotal("2026-11-03", 4_112.0, 3), DayTotal("2026-11-10", 2_200.0, 2)),
    topTransactions = listOf(TopTransaction(2_801, "2026-11-03", 3_200.0, "Rent", "#3B82F6")),
    dailyPoints =
    (1..14).map { day ->
        DailyPoint("2026-11-%02d".format(day), (day * 137 % 2_000).toDouble(), 900.0 + day * 10, 1_100.0)
    },
    monthCount = 6,
    hasEnoughHistory = true,
    consistency = listOf(Consistency("Daily Food", 100.0, 4_100.0, 4_100.0, 0.12, 24_600.0, "#F59E0B")),
    growth = listOf(Growth("Daily Food", 3_900.0, 4_300.0, 10.3, 80.0, 24_600.0, "#F59E0B")),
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
    total = 7_210.0,
    count = 3,
    avgPerTx = 328.0,
    sharePct = 39.1,
    baseline = 5_462.0,
    changePct = 32.0,
    months =
    (11L downTo 0L).map { back ->
        val month = YearMonth.from(to).minusMonths(back)
        MonthValue(month, if (back == 0L) 7_210.0 else 5_000.0 + back * 120)
    },
    tags = listOf(DrillTag(0, "Daily Food", "#F59E0B", 4_020.0, 2), DrillTag(1, "Grocery", "#22C55E", 2_370.0, 1)),
    expenses =
    listOf(
        sampleExpense(3, "2026-11-14", 18_900, "Jollibee lunch", FOOD_TAG, "12:20:00"),
        sampleExpense(2, "2026-11-13", 112_875, "SM Supermarket", GROCERY_TAG, "18:42:00"),
        sampleExpense(1, "2026-11-13", 9_500, "Lunch, carinderia", FOOD_TAG, "12:05:00"),
    ),
)
