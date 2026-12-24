package com.wineff.akonmoney.ui.feature.insights.momentum

import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.MomentumBin
import com.wineff.akonmoney.domain.report.MomentumCategoryAverage
import com.wineff.akonmoney.domain.report.MomentumDay
import com.wineff.akonmoney.domain.report.MomentumPurchase
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MomentumRules
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatPercentPoints
import com.wineff.akonmoney.ui.core.format.formatRatio
import com.wineff.akonmoney.ui.core.format.roundsToZeroPercent
import java.time.LocalDate
import kotlin.math.abs

fun momentumRange(period: InsightsPeriod, today: LocalDate): DateRange =
    if (period.range == InsightsRange.All) DateRange() else period.resolve(today)

fun momentumSummary(report: MomentumReport): MomentumSummary = when {
    report.transactionCount == 0 -> MomentumSummary.NoSpending

    report.events.isEmpty() -> MomentumSummary.NoBigPurchases

    report.verdict == MomentumVerdict.NotEnough ->
        MomentumSummary.NeedsMore(report.rules.minCounted, report.countedCount)

    else -> MomentumSummary.Ready(formatRatio(report.averageRatio, MomentumConstants.ROW_RATIO_DECIMALS))
}

fun momentumEmpty(report: MomentumReport): MomentumEmpty? = when {
    report.transactionCount == 0 -> MomentumEmpty.NoSpending
    report.events.isEmpty() -> MomentumEmpty.NoBigPurchases
    else -> null
}

internal class MomentumTags(tags: List<Tag>) {
    private val byId = tags.associateBy { it.id }
    private val byName = tags.distinctBy { it.name }.associateBy { it.name }

    fun of(tagId: Long?, name: String, color: String): Tag = tagId?.let(byId::get)
        ?: byName[name]
        ?: Tag(MomentumConstants.FALLBACK_TAG_ID, name, color, "", isTransfer = false)

    fun known(ids: List<Long>): List<Tag> = ids.mapNotNull(byId::get)
}

fun ratioTone(ratio: Double, rules: MomentumRules): RatioTone = when {
    ratio >= rules.busierAt -> RatioTone.Warm
    ratio <= rules.quieterAt -> RatioTone.Cool
    else -> RatioTone.Neutral
}

fun gaugeMark(ratio: Double): Float =
    ((ratio - MomentumConstants.GAUGE_MIN) / MomentumConstants.GAUGE_SPAN).coerceIn(0.0, 1.0).toFloat()

fun verdictUi(report: MomentumReport, format: CurrencyFormat, custom: Boolean, leftOut: List<String>): VerdictUi {
    val change = report.changePct / MomentumConstants.PERCENT
    val direction =
        when {
            roundsToZeroPercent(change) -> ChangeDirection.Same
            change > 0 -> ChangeDirection.More
            else -> ChangeDirection.Less
        }
    return VerdictUi(
        verdict = report.verdict,
        ratio = formatRatio(report.averageRatio, MomentumConstants.EXACT_RATIO_DECIMALS),
        mark = gaugeMark(report.averageRatio),
        counted = report.countedCount,
        needed = report.rules.minCounted,
        normalWeek = money(report.normalWeekMinor, format),
        change = formatPercentPoints(abs(report.changePct), MomentumConstants.PERCENT_DECIMALS),
        direction = direction,
        stillCounting = report.stillCountingCount,
        threshold = money(report.thresholdMinor, format),
        custom = custom,
        leftOut = leftOut,
        quieterAt = formatRatio(report.rules.quieterAt, MomentumConstants.EXACT_RATIO_DECIMALS),
        busierAt = formatRatio(report.rules.busierAt, MomentumConstants.EXACT_RATIO_DECIMALS),
        lowMark = gaugeMark(report.rules.quieterAt),
        highMark = gaugeMark(report.rules.busierAt),
        windowDays = report.rules.windowDays,
    )
}

internal fun money(minor: Long, format: CurrencyFormat): String = formatMoney(minor, format, FractionMode.Auto)

private fun counted(day: MomentumDay): Long = if (day.future) 0L else day.totalMinor

internal fun purchaseUi(
    purchase: MomentumPurchase,
    report: MomentumReport,
    tags: MomentumTags,
    format: CurrencyFormat,
): PurchaseUi {
    val days = purchase.before + purchase.after
    val stripScale = maxOf(1L, days.maxOfOrNull(::counted) ?: 0L)
    val chartScale = maxOf(stripScale, report.normalDayMinor)
    val normalDay = report.normalDayMinor
    fun bar(day: MomentumDay) = DayBarUi(
        date = day.date,
        strip = counted(day).toFloat() / stripScale,
        chart = counted(day).toFloat() / chartScale,
        future = day.future,
        otherBig = !day.future && day.otherBigMinor > 0,
    )
    return PurchaseUi(
        id = purchase.id,
        tag = tags.of(purchase.tagId, purchase.category, purchase.color),
        date = purchase.date,
        amount = money(purchase.amountMinor, format),
        tagNames = purchase.tags,
        ratio = formatRatio(purchase.ratio, MomentumConstants.ROW_RATIO_DECIMALS),
        ratioExact = formatRatio(purchase.ratio, MomentumConstants.EXACT_RATIO_DECIMALS),
        tone = ratioTone(purchase.ratio, report.rules),
        stillCounting = purchase.stillCounting,
        daysElapsed = purchase.daysElapsed,
        before = purchase.before.map(::bar),
        after = purchase.after.map(::bar),
        stripNormal = (normalDay.toFloat() / stripScale).takeIf { normalDay in 1..stripScale },
        chartNormal = normalDay.toFloat() / chartScale,
        beforeTotal = money(purchase.beforeTotalMinor, format),
        afterTotal = money(purchase.afterTotalMinor, format),
        normalWeek = money(purchase.baselineWeekMinor, format),
        normalDay = money(normalDay, format),
        others =
        purchase.others.map {
            OtherBuyUi(it.id, it.date, money(it.amountMinor, format), tags.of(it.tagId, it.category, it.color))
        },
        othersTotal = money(purchase.othersTotalMinor, format),
        windowDays = report.rules.windowDays,
    )
}

private fun binBound(value: Double?): String? = value?.let { formatRatio(it, MomentumConstants.BIN_DECIMALS) }

fun binsUi(bins: List<MomentumBin>): List<BinUi> {
    val largest = maxOf(1, bins.maxOfOrNull { it.count } ?: 0)
    return bins.map { bin ->
        val max = bin.maxRatio
        BinUi(
            min = binBound(bin.minRatio),
            max = binBound(max),
            count = bin.count,
            fraction = bin.count.toFloat() / largest,
            cool = max != null && max <= MomentumConstants.NEUTRAL_RATIO,
        )
    }
}

internal fun categoryUi(average: MomentumCategoryAverage, tags: MomentumTags): CategoryUi {
    val position =
        (minOf(average.averageRatio, MomentumConstants.CATEGORY_MAX_RATIO) / MomentumConstants.CATEGORY_MAX_RATIO)
            .toFloat()
    val warm = average.averageRatio >= MomentumConstants.NEUTRAL_RATIO
    return CategoryUi(
        tag = tags.of(average.tagId, average.category, average.color),
        count = average.count,
        ratio = formatRatio(average.averageRatio, MomentumConstants.EXACT_RATIO_DECIMALS),
        start = if (warm) MomentumConstants.CENTER else position,
        width = abs(position - MomentumConstants.CENTER),
        warm = warm,
    )
}
