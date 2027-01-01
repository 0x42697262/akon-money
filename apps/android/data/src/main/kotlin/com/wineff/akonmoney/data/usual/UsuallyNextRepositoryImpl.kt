package com.wineff.akonmoney.data.usual

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CurrencyTable
import com.wineff.akonmoney.data.tag.payeeTagMode
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.ffi.UsualNextOut
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import java.time.LocalDate

internal class UsuallyNextRepositoryImpl(private val runner: CoreRunner) : UsuallyNextRepository {
    override fun predictions(today: LocalDate): Flow<List<UsualNext>> = runner.changes
        .onStart { emit(Unit) }
        .mapLatest { predictionsOrNone(today) }

    private suspend fun predictionsOrNone(today: LocalDate): List<UsualNext> = try {
        runner.call { store.usuallyNext(today.toString(), zoneId(), payeeTagMode()).map { it.toDomain(currencies) } }
    } catch (ignored: DomainError) {
        emptyList()
    }

    override suspend fun dismiss(prediction: UsualNext, today: LocalDate) = runner.write {
        store.dismissUsuallyNext(prediction.group, prediction.member, today.toString(), zoneId())
    }
}

private fun UsualNextOut.toDomain(currencies: CurrencyTable): UsualNext = UsualNext(
    group = group,
    member = member,
    note = note,
    amountMinor = amountMinor,
    currency = currencies.of(currencyCode, currencyExponent.toInt()),
    tagIds = tagIds,
    count = count.toInt(),
    withNote = withNote,
)
