package com.wineff.akonmoney.ui.feature.insights.unusual

import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatRatio
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

fun unusualRange(period: InsightsPeriod, today: LocalDate): DateRange =
    if (period.range == InsightsRange.All) DateRange() else period.resolve(today)

fun unusualSummary(report: UnusualSpending, today: LocalDate): UnusualSummary {
    if (report.transactionCount == 0L) return UnusualSummary.NotEnoughData
    val month = YearMonth.from(today)
    val count = report.expenses.count { YearMonth.from(it.date) == month }
    return if (count > 0) UnusualSummary.ThisMonth(count) else UnusualSummary.Quiet
}

fun ratioText(value: Double): String = formatRatio(value, UnusualConstants.RATIO_DECIMALS)

private fun trimmedDecimal(text: String): String = if (UnusualConstants.DECIMAL_POINT in text) {
    text.trimEnd(UnusualConstants.TRAILING_ZERO).trimEnd(UnusualConstants.DECIMAL_POINT)
} else {
    text
}

private fun percentText(value: Double): String =
    trimmedDecimal(formatRatio(value, UnusualConstants.PERCENT_DECIMALS)) + UnusualConstants.PERCENT_SIGN

private class TagLookup(tags: List<Tag>) {
    private val byName = tags.distinctBy { it.name }.associateBy { it.name }

    fun of(name: String, color: String): Tag =
        byName[name] ?: Tag(UnusualConstants.FALLBACK_TAG_ID, name, color, "", isTransfer = false)
}

private fun daySeed(date: LocalDate) = HistorySeed(from = date, to = date)

fun unusualRows(report: UnusualSpending, tags: List<Tag>, format: CurrencyFormat): List<UnusualRowUi> {
    val lookup = TagLookup(tags)
    return report.expenses.take(UnusualConstants.FEED_MAX).map { expense ->
        UnusualRowUi(
            id = expense.id,
            tag = lookup.of(expense.category, expense.color),
            date = expense.date,
            amount = formatMoney(expense.amountMinor, format, FractionMode.Auto),
            note = expense.note.trim(),
            severity = expense.severity,
            multiple = expense.multipleOfMedian?.let(::ratioText),
            median = formatMoney(expense.medianMinor, format, FractionMode.Never),
            history = daySeed(expense.date),
        )
    }
}

fun spikeRows(report: UnusualSpending, tags: List<Tag>, format: CurrencyFormat): List<SpikeRowUi> {
    val lookup = TagLookup(tags)
    val historical = report.expenses.mapTo(HashSet()) { it.id }
    return report.spikes.take(UnusualConstants.FEED_MAX).map { spike ->
        SpikeRowUi(
            id = spike.id,
            tag = lookup.of(spike.category, spike.color),
            date = spike.date,
            amount = formatMoney(spike.amountMinor, format, FractionMode.Auto),
            note = spike.note.trim(),
            kind = spike.kind,
            ratio = spike.ratioToMedian?.takeIf { spike.kind != SpikeKind.FreshReturn }?.let(::ratioText),
            baseline = formatMoney(spike.rollingMedianMinor, format, FractionMode.Never),
            gapDays = spike.gapDays?.takeIf { spike.kind != SpikeKind.Spike },
            rare = spike.id in historical,
            history = daySeed(spike.date),
        )
    }
}

fun rateChart(report: UnusualSpending): RateChartUi? {
    if (report.rates.size < UnusualConstants.MIN_RATE_MONTHS) return null
    return RateChartUi(
        months = report.rates.map { it.month },
        rates = report.rates.map { it.rate },
        rateTexts = report.rates.map { percentText(it.rate) },
        baseline = report.baselinePct,
        baselineText = percentText(report.baselinePct),
        latest = percentText(report.rates.last().rate),
    )
}

fun heatmap(report: UnusualSpending, tags: List<Tag>): HeatmapUi? {
    if (report.heatCategories.isEmpty() || report.heatMonths.isEmpty()) return null
    val lookup = TagLookup(tags)
    val counts = report.heat.associate { (it.category to it.month) to it.count.toInt() }
    val colors = report.expenses.associate { it.category to it.color }
    return HeatmapUi(
        months = report.heatMonths,
        rows =
        report.heatCategories.map { category ->
            HeatRowUi(
                tag = lookup.of(category, colors[category].orEmpty()),
                counts = report.heatMonths.map { counts[category to it] ?: 0 },
            )
        },
    )
}

fun returnLanes(report: UnusualSpending, tags: List<Tag>): ReturnsUi? {
    val first = report.first
    val last = report.last
    if (first == null || last == null) return null
    val lookup = TagLookup(tags)
    val days = maxOf(1L, ChronoUnit.DAYS.between(first, last)).toFloat()
    fun at(date: LocalDate): Float = ChronoUnit.DAYS.between(first, date) / days
    return ReturnsUi(
        lanes =
        report.returns.take(UnusualConstants.MAX_LANES).map { lane ->
            ReturnLaneUi(
                tag = lookup.of(lane.category, lane.color),
                spans = lane.periods.map { LaneSpanUi(at(it.start), at(it.end)) },
                marks = lane.marks.map { at(it.date) },
                returns = lane.marks.size,
                lastReturn = lane.marks.lastOrNull()?.date,
                lastGap = lane.marks.lastOrNull()?.gapDays,
            )
        },
        first = first,
        last = last,
    )
}
