package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.model.AmountRange
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import java.io.Serializable
import java.time.LocalDate
import java.time.YearMonth

enum class Period { All, ThisMonth, LastMonth, ThreeMonths, Custom, Month, Day }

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

    fun withPeriod(next: Period, from: LocalDate? = null, to: LocalDate? = null): HistoryFilter =
        copy(period = next, from = from, to = to)

    fun withMonth(month: YearMonth): HistoryFilter = withPeriod(Period.Month, month.atDay(1), month.atEndOfMonth())

    fun withDay(day: LocalDate): HistoryFilter = withPeriod(Period.Day, day, day)

    fun reset(): HistoryFilter = HistoryFilter(search = search)

    companion object {
        private const val serialVersionUID: Long = 1L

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

            Period.Custom, Period.Month, Period.Day -> DateRange(from, to)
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
