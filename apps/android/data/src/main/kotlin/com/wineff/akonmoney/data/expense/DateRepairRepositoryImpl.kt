package com.wineff.akonmoney.data.expense

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CurrencyTable
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.domain.model.UndatedExpense
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.ffi.UndatedExpenseOut
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

internal class DateRepairRepositoryImpl(private val runner: CoreRunner) : DateRepairRepository {
    override fun expensesNeedingDate(): Flow<List<UndatedExpense>> = runner.observe {
        store.expensesNeedingDate(zoneId()).map { it.toDomain(currencies) }
    }

    override suspend fun setDate(id: Long, date: LocalDate) {
        runner.write { store.setSpentAt(id, date.toString(), zoneId()) }
    }
}

internal fun UndatedExpenseOut.toDomain(currencies: CurrencyTable): UndatedExpense = UndatedExpense(
    id = id,
    amountDisplay = amountDisplay,
    currency = currencies.of(currencyCode),
    notes = notes,
    savedAs = spentAt,
    tags = tags.map { it.toDomain() },
)
