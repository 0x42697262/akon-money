package com.wineff.akonmoney.domain.model

import com.wineff.akonmoney.domain.DomainConstants
import java.time.LocalDate
import java.time.OffsetDateTime

data class Expense(
    val id: Long,
    val amountMinor: Long,
    val currency: Currency,
    val mainAmountMinor: Long,
    val mainCurrency: Currency,
    val exchangeRate: String,
    val rateSource: RateOrigin,
    val rateDate: LocalDate?,
    val notes: String,
    val spentAt: String,
    val spentOn: LocalDate,
    val createdAt: String,
    val updatedAt: String,
    val tags: List<Tag>,
    val amountDisplay: String,
    val mainAmountDisplay: String,
    val pendingRebase: Boolean = false,
) {
    val isForeign: Boolean get() = currency.code != mainCurrency.code

    val isSpending: Boolean get() = tags.none { it.isTransfer }
}

data class UndatedExpense(
    val id: Long,
    val amountDisplay: String,
    val currency: Currency,
    val notes: String,
    val savedAs: String,
    val tags: List<Tag>,
)

sealed interface DraftAmount {
    data class Expression(val text: String) : DraftAmount

    data class Minor(val value: Long) : DraftAmount
}

data class ExpenseDraft(
    val amount: DraftAmount,
    val notes: String,
    val spentAt: OffsetDateTime,
    val tagIds: List<Long>,
    val currencyCode: String? = null,
    val rate: ExchangeRate? = null,
)

data class DateRange(val from: LocalDate? = null, val to: LocalDate? = null)

data class AmountRange(val minMinor: Long? = null, val maxMinor: Long? = null)

data class DaySummary(
    val date: LocalDate,
    val spentMinor: Long,
    val count: Int,
    val transferCount: Int,
    val transferMinor: Long = 0,
    val recurringMinor: Long = 0,
) {
    val everydayMinor: Long get() = (spentMinor - recurringMinor).coerceAtLeast(0)
}

enum class ExpenseSort {
    Newest,
    Oldest,
    HighestAmount,
    LowestAmount,
}

enum class TagFilterState {
    Off,
    Include,
    Exclude,
}

data class ExpenseQuery(
    val search: String? = null,
    val tagFilters: Map<Long, TagFilterState> = emptyMap(),
    val range: DateRange = DateRange(),
    val amount: AmountRange = AmountRange(),
    val weekdays: List<Int> = emptyList(),
    val sort: ExpenseSort = ExpenseSort.Newest,
    val page: Int = 0,
    val pageSize: Int = DomainConstants.DEFAULT_PAGE_SIZE,
) {
    val includeTagIds: List<Long> get() = tagFilters.filterValues { it == TagFilterState.Include }.keys.sorted()
    val excludeTagIds: List<Long> get() = tagFilters.filterValues { it == TagFilterState.Exclude }.keys.sorted()
}

data class Page<T>(val items: List<T>, val total: Long, val page: Int, val pageSize: Int)
