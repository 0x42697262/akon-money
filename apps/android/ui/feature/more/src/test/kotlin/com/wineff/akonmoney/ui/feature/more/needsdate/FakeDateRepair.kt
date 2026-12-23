package com.wineff.akonmoney.ui.feature.more.needsdate

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.UndatedExpense
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.ui.feature.more.FailureSwitch
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate

private const val SAVE_FAILURE = "synthetic save failure"

val PHP = Currency("PHP", "₱", 2, true)
val USD = Currency("USD", "$", 2, true)

val SAMPLE_UNDATED =
    listOf(
        UndatedExpense(
            id = 4,
            amountDisplay = "$12.50",
            currency = USD,
            notes = "Airport taxi",
            savedAs = "+12026-07-08",
            tags = listOf(Tag(80, "Travel", "#5856D6", "Trips", false), Tag(3, "Coffee", "#A2845E", "Food", false)),
        ),
        UndatedExpense(9, "₱245.00", PHP, "", "-0001-01-01", listOf(Tag(0, "Daily Food", "#FF9500", "Food", false))),
        UndatedExpense(11, "₱80.00", PHP, "Snacks", "", listOf()),
    )

class FakeDateRepair(rows: List<UndatedExpense> = SAMPLE_UNDATED) : DateRepairRepository {
    val rows = MutableStateFlow(rows)
    val saved = mutableListOf<Pair<Long, LocalDate>>()
    val failure = FailureSwitch(failing = false)
    var failSaves = false

    override fun expensesNeedingDate(): Flow<List<UndatedExpense>> = failure.guard(rows)

    override suspend fun setDate(id: Long, date: LocalDate) {
        if (failSaves) throw DomainError.Storage(SAVE_FAILURE)
        saved += id to date
        rows.value = rows.value.filterNot { it.id == id }
    }
}
