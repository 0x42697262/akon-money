package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.UnusualDayRule
import com.wineff.akonmoney.domain.report.UnusualDays
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FormatConstants
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.dayLabel
import com.wineff.akonmoney.ui.core.format.formatCompact
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatSignedPercent
import java.math.BigDecimal
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal fun Expense.isSpending(): Boolean = tags.none { it.isTransfer }

internal fun Expense.toItem(zone: ZoneId, currency: CurrencyFormat): HistoryItem = HistoryItem(
    id = id,
    note = notes,
    tags = tags,
    date = spentOn,
    time = runCatching { OffsetDateTime.parse(spentAt).atZoneSameInstant(zone).toLocalTime() }.getOrNull(),
    amount = formatMoney(mainAmountMinor, currency, FractionMode.Auto),
    amountMinor = mainAmountMinor,
    isTransfer = !isSpending(),
    ratePending = rateSource == RateOrigin.EcbProvisional,
)

internal fun timelineEntries(
    items: List<HistoryItem>,
    group: TimelineGroup,
    days: Map<LocalDate, DaySummary>,
    today: LocalDate,
    currency: CurrencyFormat,
    weekStart: WeekStart = WeekStart.Monday,
    locale: Locale = Locale.getDefault(),
): List<TimelineEntry> {
    if (group != TimelineGroup.Timeline) return items.map { TimelineEntry.Row(it) }
    val entries = mutableListOf<TimelineEntry>()
    var current: Pair<LocalDate, LocalDate>? = null
    items.forEach { item ->
        val bounds = bucketOf(item.date, group, weekStart)
        if (bounds != current) {
            current = bounds
            val (from, to) = bounds
            val inside = days.values.filter { !it.date.isBefore(from) && !it.date.isAfter(to) }
            val spent = inside.takeIf { list -> list.any { it.count > 0 } }?.sumOf { it.spentMinor }
            entries +=
                TimelineEntry.Day(
                    date = from,
                    label = dayLabel(from, today, locale),
                    total = spent?.let { formatMoney(it, currency, FractionMode.Auto) },
                    kind = group,
                    to = to,
                )
        }
        entries += TimelineEntry.Row(item)
    }
    return entries
}

internal fun bucketOf(date: LocalDate, group: TimelineGroup, weekStart: WeekStart): Pair<LocalDate, LocalDate> =
    when (group) {
        TimelineGroup.Week -> {
            val first = if (weekStart == WeekStart.Sunday) DayOfWeek.SUNDAY else DayOfWeek.MONDAY
            val start = date.with(TemporalAdjusters.previousOrSame(first))
            start to start.plusDays(HistoryConstants.DAYS_PER_WEEK - 1)
        }

        TimelineGroup.Month -> YearMonth.from(date).let { it.atDay(1) to it.atEndOfMonth() }

        TimelineGroup.Day, TimelineGroup.Timeline, TimelineGroup.Plain -> date to date
    }

internal fun summaryRows(
    days: List<DaySummary>,
    group: TimelineGroup,
    today: LocalDate,
    currency: CurrencyFormat,
    weekStart: WeekStart = WeekStart.Monday,
    locale: Locale = Locale.getDefault(),
    oldestFirst: Boolean = false,
): List<SummaryRow> {
    val buckets = days.groupBy { bucketOf(it.date, group, weekStart) }
    val largest = buckets.values.maxOfOrNull { list -> list.sumOf { it.spentMinor } }?.takeIf { it > 0 } ?: 1L
    val ordered = if (oldestFirst) buckets.keys.sortedBy { it.first } else buckets.keys.sortedByDescending { it.first }
    return ordered.map { bounds ->
        val list = buckets.getValue(bounds)
        val (from, to) = bounds
        val spent = list.sumOf { it.spentMinor }
        SummaryRow(
            level = group,
            from = from,
            to = to,
            label = summaryLabel(group, from, to, today, locale),
            count = list.sumOf { it.count + it.transferCount },
            days = list.count { it.count + it.transferCount > 0 },
            total = formatMoney(spent, currency, FractionMode.Auto),
            fraction = spent.toFloat() / largest,
        )
    }
}

internal fun timelineSummary(days: List<DaySummary>, currency: CurrencyFormat): TimelineSummary = TimelineSummary(
    total = formatMoney(days.sumOf { it.spentMinor }, currency, FractionMode.Auto),
    count = days.sumOf { it.count + it.transferCount },
)

private fun summaryLabel(group: TimelineGroup, from: LocalDate, to: LocalDate, today: LocalDate, locale: Locale) =
    when (group) {
        TimelineGroup.Month -> monthLabel(from, locale)
        TimelineGroup.Week -> weekLabel(from, to, today, locale)
        else -> dayTitle(from, today, locale)
    }

internal fun dayTitle(date: LocalDate, today: LocalDate, locale: Locale): String = date.format(
    DateTimeFormatter.ofPattern(
        if (date.year == today.year) HistoryConstants.DAY_TITLE_PATTERN else HistoryConstants.DAY_TITLE_YEAR_PATTERN,
        locale,
    ),
)

internal fun monthLabel(date: LocalDate, locale: Locale): String =
    date.format(DateTimeFormatter.ofPattern(HistoryConstants.MONTH_TITLE_PATTERN, locale))

internal fun weekLabel(from: LocalDate, to: LocalDate, today: LocalDate, locale: Locale): String {
    val withYear = from.year != to.year || from.year != today.year
    val start =
        DateTimeFormatter.ofPattern(
            if (withYear) HistoryConstants.DAY_YEAR_PATTERN else HistoryConstants.DAY_PATTERN,
            locale,
        )
    val end =
        DateTimeFormatter.ofPattern(
            when {
                withYear -> HistoryConstants.DAY_YEAR_PATTERN
                from.month == to.month -> HistoryConstants.DAY_OF_MONTH_PATTERN
                else -> HistoryConstants.DAY_PATTERN
            },
            locale,
        )
    return from.format(start) + HistoryConstants.RANGE_SEPARATOR + to.format(end)
}

internal fun monthTotals(days: List<DaySummary>, currency: CurrencyFormat): Map<YearMonth, String> = days
    .groupBy { YearMonth.from(it.date) }
    .mapValues { (_, list) -> formatMoney(list.sumOf { it.spentMinor }, currency, FractionMode.Never) }

internal fun monthCards(
    days: List<DaySummary>,
    today: LocalDate,
    currency: CurrencyFormat,
    rule: UnusualDayRule = UnusualDayRule.DEFAULT,
    curves: List<MonthCurve> = emptyList(),
): List<MonthCard> {
    val byMonth = days.groupBy { YearMonth.from(it.date) }
    val unusual = UnusualDays.markSummaries(days, rule)
    val currentMonth = YearMonth.from(today)
    val curveOf = curves.associateBy { it.month }
    return byMonth.keys.sortedDescending().map { month ->
        val list = byMonth.getValue(month)
        val total = list.sumOf { it.spentMinor }
        val isCurrent = month == currentMonth
        val curve = curveOf[month]
        val ratio = curve?.changeVsNormal
        MonthCard(
            month = month,
            total = formatMoney(total, currency, FractionMode.Never),
            count = list.sumOf { it.count + it.transferCount },
            isCurrent = isCurrent,
            change = ratio?.let { formatSignedPercent(it) },
            trend =
            when {
                ratio == null || ratio == 0.0 -> Trend.Flat
                ratio > 0 -> Trend.Up
                else -> Trend.Down
            },
            bars = dayBars(month, list, today, unusual, currency),
            curve = curve?.toUi(currency),
        )
    }
}

private fun MonthCurve.toUi(currency: CurrencyFormat): MonthCurveUi = MonthCurveUi(
    cumulative = cumulative,
    median = normal?.median.orEmpty(),
    low = normal?.low.orEmpty(),
    high = normal?.high.orEmpty(),
    lastMonth = lastMonth,
    projection = projection,
    projectedTotal = projectedTotalMinor?.let { formatMoney(it, currency, FractionMode.Never) },
    projectedShort =
    projectedTotalMinor?.let {
        currency.symbol + formatCompact(BigDecimal.valueOf(it, currency.exponent).toDouble())
    },
    perDay = formatMoney(perDayMinor, currency, FractionMode.Never),
    medianDay = formatMoney(medianDayMinor, currency, FractionMode.Never),
    biggest = formatMoney(biggestDayMinor, currency, FractionMode.Never),
    changePercent =
    changeVsNormal?.let {
        formatSignedPercent(it)
            .removePrefix(FormatConstants.PLUS_SIGN.toString())
            .removePrefix(FormatConstants.MINUS_SIGN.toString())
    },
    lastDay = month.atDay(elapsedDays.coerceIn(1, month.lengthOfMonth())),
)

private fun dayBars(
    month: YearMonth,
    days: List<DaySummary>,
    today: LocalDate,
    unusual: Set<LocalDate>,
    currency: CurrencyFormat,
): List<DayBar> {
    val byDay = days.associateBy { it.date }
    val scale =
        days.maxOfOrNull { it.everydayMinor }?.takeIf { it > 0 }
            ?: days.maxOfOrNull { it.spentMinor + it.transferMinor }?.takeIf { it > 0 }
            ?: 1L
    return (1..month.lengthOfMonth()).map { dayOfMonth ->
        val date = month.atDay(dayOfMonth)
        val summary = byDay[date]
        val everyday = summary?.everydayMinor ?: 0L
        val colored = (everyday.toFloat() / scale).coerceAtMost(1f)
        val muted = ((summary?.mutedMinor ?: 0L).toFloat() / scale).coerceAtMost(1f - colored)
        DayBar(
            date = date,
            fraction = colored + muted,
            mutedFraction = muted,
            isHigh = date in unusual,
            isFuture = date.isAfter(today),
            amount = formatMoney(summary?.spentMinor ?: 0L, currency, FractionMode.Auto),
        )
    }
}

private val DaySummary.mutedMinor: Long get() = recurringMinor + transferMinor

internal fun activeFilters(
    filter: HistoryFilter,
    tags: Map<Long, Tag>,
    currency: CurrencyFormat,
    group: TimelineGroup = TimelineGroup.Timeline,
): List<ActiveFilter> = buildList {
    if (filter.period != Period.All) add(ActiveFilter.Dates(filter.period, filter.from, filter.to))
    filter.includeTagIds.mapNotNull { tags[it] }.takeIf { it.isNotEmpty() }?.let { add(ActiveFilter.Include(it)) }
    filter.excludeTagIds.mapNotNull { tags[it] }.takeIf { it.isNotEmpty() }?.let { add(ActiveFilter.Exclude(it)) }
    if (filter.minAmountMinor != null || filter.maxAmountMinor != null) {
        add(
            ActiveFilter.Amount(
                low = formatMoney(filter.minAmountMinor ?: 0, currency, FractionMode.Auto),
                high = filter.maxAmountMinor?.let { formatMoney(it, currency, FractionMode.Auto) },
            ),
        )
    }
    if (filter.weekdays.isNotEmpty()) add(ActiveFilter.Weekdays(filter.weekdays.map(DayOfWeek::of)))
    if (filter.sort != ExpenseSort.Newest) add(ActiveFilter.Sorted(filter.sort))
    if (group.isSummary) add(ActiveFilter.Grouped(group))
}

internal fun HistoryFilter.without(filter: ActiveFilter): HistoryFilter = when (filter) {
    is ActiveFilter.Dates -> drillBack() ?: withPeriod(Period.All)
    is ActiveFilter.Include -> copy(includeTagIds = emptyList())
    is ActiveFilter.Exclude -> copy(excludeTagIds = emptyList())
    is ActiveFilter.Amount -> copy(minAmountMinor = null, maxAmountMinor = null)
    is ActiveFilter.Weekdays -> copy(weekdays = emptyList())
    is ActiveFilter.Sorted -> copy(sort = ExpenseSort.Newest)
    is ActiveFilter.Grouped -> copy(groupOverride = null)
}

internal fun quickTags(filter: HistoryFilter, mostUsed: List<Tag>, all: List<Tag>): List<Tag> {
    val byId = all.associateBy { it.id }
    val chosen = (filter.includeTagIds + filter.excludeTagIds).mapNotNull { byId[it] }
    val extra = (mostUsed + all).filterNot { tag -> chosen.any { it.id == tag.id } }.distinctBy { it.id }
    return chosen + extra.take((HistoryConstants.QUICK_TAGS - chosen.size).coerceAtLeast(0))
}
