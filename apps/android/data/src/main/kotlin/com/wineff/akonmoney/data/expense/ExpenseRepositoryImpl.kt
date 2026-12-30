package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.data.core.toInput
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.NewExpenseInput
import com.wineff.akonmoney.ffi.SortInput
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal class ExpenseRepositoryImpl(private val runner: CoreRunner) : ExpenseRepository {
    override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> =
        runner.observe { store.listExpenses(query.toInput(), zoneId()).toDomain(currencies) }

    override fun expense(id: Long): Flow<Expense> = runner.observe {
        store.getExpense(id, zoneId()).toDomain(currencies)
    }

    override fun daySummaries(query: ExpenseQuery): Flow<List<DaySummary>> = runner.observe {
        store.daySummaries(query.toInput(), zoneId()).map { it.toDomain() }
    }

    override fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>> = runner.observe {
        store.monthCurves(query.toInput(), asOf.toString(), zoneId()).map { it.toDomain() }
    }

    override suspend fun get(id: Long): Expense = runner.call { store.getExpense(id, zoneId()).toDomain(currencies) }

    override suspend fun create(draft: ExpenseDraft): Expense =
        runner.write { store.createExpense(inputOf(draft), zoneId()).toDomain(currencies) }

    override suspend fun update(id: Long, draft: ExpenseDraft): Expense =
        runner.write { store.updateExpense(id, inputOf(draft), zoneId()).toDomain(currencies) }

    override suspend fun delete(id: Long): Expense = runner.write {
        val existing = store.getExpense(id, zoneId()).toDomain(currencies)
        store.deleteExpense(id)
        existing
    }

    override suspend fun restore(deleted: Expense): Expense =
        runner.write { store.createExpense(restoreInputOf(deleted), zoneId()).toDomain(currencies) }

    override suspend fun deleteMany(ids: List<Long>): List<Expense> =
        runner.write { store.deleteExpenses(ids, zoneId()).map { it.toDomain(currencies) } }

    override suspend fun restoreMany(deleted: List<Expense>): List<Expense> = runner.write {
        store.restoreExpenses(deleted.map(::restoreInputOf), zoneId()).map { it.toDomain(currencies) }
    }

    override suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int =
        runner.write { store.retagExpenses(expenseIds, addTagIds, removeTagIds).toInt() }
}

private val spentAtFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern(DataConstants.SPENT_AT_PATTERN)

internal fun CoreSession.inputOf(draft: ExpenseDraft): NewExpenseInput {
    val currencyCode = draft.currencyCode ?: store.mainCurrency().code
    val amountMinor =
        when (val amount = draft.amount) {
            is DraftAmount.Expression -> core.evaluateAmount(amount.text, currencyCode)
            is DraftAmount.Minor -> amount.value
        }
    return NewExpenseInput(
        amountMinor = amountMinor,
        notes = draft.notes,
        spentAt = draft.spentAt.format(spentAtFormatter),
        tagIds = draft.tagIds,
        currencyCode = currencyCode,
        rate = draft.rate?.toInput(),
    )
}

internal fun restoreInputOf(deleted: Expense): NewExpenseInput {
    val rateDate = deleted.rateDate
    val rate =
        if (deleted.isForeign && deleted.rateSource != RateOrigin.Same && rateDate != null) {
            ExchangeRate(deleted.exchangeRate, deleted.rateSource, rateDate).toInput()
        } else {
            null
        }
    return NewExpenseInput(
        amountMinor = deleted.amountMinor,
        notes = deleted.notes,
        spentAt = deleted.spentAt,
        tagIds = deleted.tags.map { it.id },
        currencyCode = deleted.currency.code,
        rate = rate,
    )
}

internal fun ExpenseQuery.toInput(): ExpenseQueryInput = ExpenseQueryInput(
    search = search?.trim()?.takeIf { it.isNotEmpty() },
    tagIds = includeTagIds,
    excludeTagIds = excludeTagIds,
    from = range.from?.toString(),
    to = range.to?.toString(),
    minAmountMinor = amount.minMinor,
    maxAmountMinor = amount.maxMinor,
    weekdays = weekdays,
    sort = sort.toInput(),
    page = page.toLong().coerceAtLeast(0),
    pageSize = pageSize.coerceIn(1, DomainConstants.MAX_PAGE_SIZE).toLong(),
)

private fun ExpenseSort.toInput(): SortInput = when (this) {
    ExpenseSort.Newest -> SortInput.NEWEST
    ExpenseSort.Oldest -> SortInput.OLDEST
    ExpenseSort.HighestAmount -> SortInput.HIGHEST_AMOUNT
    ExpenseSort.LowestAmount -> SortInput.LOWEST_AMOUNT
}
