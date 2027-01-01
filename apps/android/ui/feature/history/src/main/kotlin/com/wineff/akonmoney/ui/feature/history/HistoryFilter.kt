package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.AmountRange
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth

enum class Period { All, ThisMonth, LastMonth, ThreeMonths, Custom, Month, Day, Week }

enum class TimelineGroup {
    Month,
    Week,
    Day,
    Timeline,
    Plain,
    ;

    val isSummary: Boolean get() = this == Month || this == Week || this == Day
}

data class DrillStep(val period: Period, val from: LocalDate?, val to: LocalDate?, val group: TimelineGroup?) :
    Serializable {
    private companion object {
        private const val serialVersionUID: Long = 1L
    }
}

data class HistoryFilter(
    val search: String? = null,
    val period: Period = Period.All,
    val from: LocalDate? = null,
    val to: LocalDate? = null,
    val includeTagIds: List<Long> = emptyList(),
    val excludeTagIds: List<Long> = emptyList(),
    val minAmountMinor: Long? = null,
    val maxAmountMinor: Long? = null,
    val weekdays: List<Int> = emptyList(),
    val sort: ExpenseSort = ExpenseSort.Newest,
    val groupOverride: TimelineGroup? = null,
    val drillSteps: List<DrillStep> = emptyList(),
) : Serializable {
    val isGrouped: Boolean get() = sort == ExpenseSort.Newest || sort == ExpenseSort.Oldest

    val hasFilters: Boolean
        get() =
            period != Period.All ||
                includeTagIds.isNotEmpty() ||
                excludeTagIds.isNotEmpty() ||
                minAmountMinor != null ||
                maxAmountMinor != null ||
                weekdays.isNotEmpty() ||
                sort != ExpenseSort.Newest

    fun tagState(tagId: Long): TagFilterState = when (tagId) {
        in includeTagIds -> TagFilterState.Include
        in excludeTagIds -> TagFilterState.Exclude
        else -> TagFilterState.Off
    }

    fun cycleTag(tagId: Long): HistoryFilter = when (tagState(tagId)) {
        TagFilterState.Off -> copy(includeTagIds = ArrayList(includeTagIds + tagId))

        TagFilterState.Include ->
            copy(includeTagIds = ArrayList(includeTagIds - tagId), excludeTagIds = ArrayList(excludeTagIds + tagId))

        TagFilterState.Exclude -> copy(excludeTagIds = ArrayList(excludeTagIds - tagId))
    }

    fun withoutTag(tagId: Long): HistoryFilter =
        copy(includeTagIds = ArrayList(includeTagIds - tagId), excludeTagIds = ArrayList(excludeTagIds - tagId))

    fun withPeriod(next: Period, from: LocalDate? = null, to: LocalDate? = null): HistoryFilter =
        copy(period = next, from = from, to = to, groupOverride = null, drillSteps = emptyList())

    fun timelineGroup(preferred: HistoryGroup): TimelineGroup = when {
        !isGrouped -> TimelineGroup.Plain
        else -> groupOverride ?: preferred.toTimeline()
    }

    fun drillInto(kind: TimelineGroup, start: LocalDate, end: LocalDate): HistoryFilter {
        val step = DrillStep(period, from, to, groupOverride)
        return copy(
            period = periodOf(kind),
            from = start,
            to = end,
            groupOverride = stepDown(kind),
            drillSteps = ArrayList(drillSteps + step),
        )
    }

    fun drillBack(): HistoryFilter? {
        val step = drillSteps.lastOrNull() ?: return null
        return copy(
            period = step.period,
            from = step.from,
            to = step.to,
            groupOverride = step.group,
            drillSteps = ArrayList(drillSteps.dropLast(1)),
        )
    }

    fun withMonth(month: YearMonth): HistoryFilter = drillInto(
        TimelineGroup.Month,
        month.atDay(1),
        month.atEndOfMonth(),
    ).copy(groupOverride = TimelineGroup.Timeline)

    fun withDay(day: LocalDate): HistoryFilter = withPeriod(Period.Day, day, day)

    fun reset(): HistoryFilter = HistoryFilter(search = search)

    companion object {
        private const val serialVersionUID: Long = 3L

        fun of(seed: HistorySeed): HistoryFilter = HistoryFilter(
            period = if (seed.from != null || seed.to != null) Period.Custom else Period.All,
            from = seed.from,
            to = seed.to,
            includeTagIds = ArrayList(seed.tagIds),
            minAmountMinor = seed.minAmountMinor,
            maxAmountMinor = seed.maxAmountMinor,
            weekdays = ArrayList(seed.weekdays),
        )
    }

    fun range(today: LocalDate): DateRange {
        val month = YearMonth.from(today)
        return when (period) {
            Period.All -> DateRange()

            Period.ThisMonth -> DateRange(month.atDay(1), month.atEndOfMonth())

            Period.LastMonth -> month.minusMonths(1).let { DateRange(it.atDay(1), it.atEndOfMonth()) }

            Period.ThreeMonths ->
                DateRange(month.minusMonths(HistoryConstants.THREE_MONTHS_BACK).atDay(1), month.atEndOfMonth())

            Period.Custom, Period.Month, Period.Day, Period.Week -> DateRange(from, to)
        }
    }

    fun toQuery(today: LocalDate): ExpenseQuery = ExpenseQuery(
        search = search?.trim()?.takeIf { it.isNotEmpty() },
        tagFilters =
        includeTagIds.associateWith { TagFilterState.Include } +
            excludeTagIds.associateWith { TagFilterState.Exclude },
        range = range(today),
        amount = AmountRange(minAmountMinor, maxAmountMinor),
        weekdays = weekdays,
        sort = sort,
        pageSize = HistoryConstants.PAGE_SIZE,
    )
}

fun HistoryGroup.toTimeline(): TimelineGroup = when (this) {
    HistoryGroup.None -> TimelineGroup.Timeline
    HistoryGroup.Day -> TimelineGroup.Day
    HistoryGroup.Week -> TimelineGroup.Week
    HistoryGroup.Month -> TimelineGroup.Month
}

private fun periodOf(kind: TimelineGroup): Period = when (kind) {
    TimelineGroup.Month -> Period.Month
    TimelineGroup.Week -> Period.Week
    TimelineGroup.Day, TimelineGroup.Timeline, TimelineGroup.Plain -> Period.Day
}

private fun stepDown(kind: TimelineGroup): TimelineGroup = when (kind) {
    TimelineGroup.Month -> TimelineGroup.Week
    TimelineGroup.Week -> TimelineGroup.Day
    TimelineGroup.Day, TimelineGroup.Timeline, TimelineGroup.Plain -> TimelineGroup.Plain
}
