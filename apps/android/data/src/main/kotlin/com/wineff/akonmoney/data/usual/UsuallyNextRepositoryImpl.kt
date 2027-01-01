package com.wineff.akonmoney.data.usual

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CurrencyTable
import com.wineff.akonmoney.data.tag.payeeTagMode
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.ffi.UsualNextOut
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.retryWhen
import java.time.LocalDate

internal class UsuallyNextRepositoryImpl(private val runner: CoreRunner) : UsuallyNextRepository {
    override fun predictions(today: LocalDate): Flow<List<UsualNext>> = runner
        .observe { store.usuallyNext(today.toString(), zoneId(), payeeTagMode()).map { it.toDomain(currencies) } }
        .retryWhen { cause, _ ->
            val readFailed = cause is DomainError
            if (readFailed) {
                emit(emptyList())
                runner.changes.first()
            }
            readFailed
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
