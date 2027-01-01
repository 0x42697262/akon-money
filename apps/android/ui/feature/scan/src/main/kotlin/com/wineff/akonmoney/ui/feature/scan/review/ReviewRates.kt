package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

internal data class RateKey(val code: String, val date: LocalDate)

internal class ReviewRates(
    private val currency: CurrencyRepository,
    private val today: () -> LocalDate,
    private val onError: suspend (ErrorCode) -> Unit,
) {
    private val known = MutableStateFlow<Map<RateKey, ExchangeRate?>>(emptyMap())

    val rates: StateFlow<Map<RateKey, ExchangeRate?>> = known.asStateFlow()

    fun keys(current: SavedReview): Set<RateKey> = current.rows
        .filter { it.currencyCode != current.mainCurrency && it.exactOf() == null && it.exchangeRate == null }
        .map { RateKey(it.currencyCode, it.date ?: today()) }
        .toSet()

    suspend fun resolve(keys: Set<RateKey>) {
        keys.filterNot { it in known.value }.forEach { key -> known.update { it + (key to lookUp(key)) } }
    }

    private suspend fun lookUp(key: RateKey): ExchangeRate? = try {
        (currency.rateFor(key.code, key.date) as? RateResolution.Resolved)?.rate
    } catch (error: DomainError) {
        onError(error.code)
        null
    }

    fun rateOf(current: SavedReview, row: SavedRow, rates: Map<RateKey, ExchangeRate?> = known.value): ExchangeRate? {
        val date = row.date ?: today()
        return when {
            row.currencyCode == current.mainCurrency -> null
            row.exactOf() != null -> ExchangeRate(row.exactOf().orEmpty(), RateOrigin.Manual, date)
            else -> row.exchangeRate ?: rates[RateKey(row.currencyCode, date)]
        }
    }

    fun amountOf(current: SavedReview, row: SavedRow, rates: Map<RateKey, ExchangeRate?>) = ScanAmount(
        row.amountMinor,
        row.currencyCode,
        rateOf(current, row, rates)?.rate,
        row.mainAmountMinor.takeIf { !row.candidate },
    )

    suspend fun verdicts(
        current: SavedReview,
        plausible: suspend (SavedRow, Long, String) -> Boolean,
    ): Map<Long, Boolean> = current.rows
        .filter { it.candidate && RateKey(it.currencyCode, it.date ?: today()) in known.value }
        .associate { row ->
            val rate = known.value[RateKey(row.currencyCode, row.date ?: today())]
            val main = row.mainAmountMinor
            row.id to (rate != null && main != null && plausible(row, main, rate.rate))
        }

    suspend fun forSave(current: SavedReview, row: SavedRow, date: LocalDate): ExchangeRate? {
        if (row.currencyCode == current.mainCurrency) return null
        val key = RateKey(row.currencyCode, date)
        val found = rateOf(current, row) ?: lookUp(key)?.also { rate -> known.update { it + (key to rate) } }
        return found ?: throw DomainError.Validation(ErrorCode.RateRequired(row.currencyCode), row.currencyCode)
    }
}

internal fun SavedRow.exactOf(): String? = exactRate.takeIf { !candidate }
