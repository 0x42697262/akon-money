package com.wineff.akonmoney.data.currency

import com.wineff.akonmoney.data.RateConstants
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.storeDate
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.data.core.toInput
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.data.rates.RateRules
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.logName
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ffi.CurrencyRateInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate

internal class CurrencyRepositoryImpl(private val runner: CoreRunner, private val rateSource: RateSource) :
    CurrencyRepository {
    override suspend fun currencies(): List<Currency> = runner.call { currencies.all }

    override fun mainCurrency(): Flow<Currency> = runner.observe { store.mainCurrency().toDomain() }

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long =
        runner.call { core.evaluateAmount(expression, currencyCode) }

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long =
        runner.call { core.convertAmount(amountMinor, fromCode, rate, toCode) }

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution {
        val (from, main) = runner.call { currencies.of(currencyCode) to store.mainCurrency().toDomain() }
        return resolve(from, main, date, FetchBatch())
    }

    override suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate {
        val manual = ExchangeRate(rate.trim(), RateOrigin.Manual, date)
        runner.write { store.rememberRate(currencyCode, store.mainCurrency().code, manual.toInput()) }
        return manual
    }

    override suspend fun refreshProvisional(): Int {
        if (!onlineAllowed()) return 0
        val (main, needs) =
            runner.call {
                store.mainCurrency().toDomain() to
                    store.provisionalRateNeeds().map { need ->
                        currencies.of(need.fromCode) to storeDate(need.rateDate)
                    }
            }
        val batch = FetchBatch()
        var updated = 0
        for ((from, date) in needs) {
            val official = fetchOrNull(from, main, date, batch)?.takeIf { it.source == RateOrigin.Ecb } ?: continue
            updated += runner.write { store.applyRate(from.code, official.toInput()) }.toInt()
        }
        return updated
    }

    override fun savedRates(): Flow<List<SavedRate>> = runner.observe {
        store.listRates().map { stored -> SavedRate(stored.fromCode, stored.toCode, stored.toDomain()) }
    }

    override fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String>,
    ): Flow<MainCurrencyChange> = flow {
        val (target, needs) =
            runner.call {
                currencies.of(currencyCode) to
                    store.rebaseRateNeeds(currencyCode, zoneId()).map { need ->
                        RateNeed(need.fromCode, storeDate(need.rateDate))
                    }
            }
        val batch = FetchBatch()
        val resolved = mutableListOf<CurrencyRateInput>()
        val missing = mutableListOf<RateNeed>()
        needs.forEachIndexed { index, need ->
            emit(MainCurrencyChange.Resolving(index, needs.size))
            val rate = rateForRebase(need, target, manualRates[need], batch)
            if (rate == null) missing += need else resolved += CurrencyRateInput(need.currencyCode, rate.toInput())
        }
        emit(MainCurrencyChange.Resolving(needs.size, needs.size))
        if (missing.isNotEmpty()) {
            emit(MainCurrencyChange.NeedsManualRates(missing))
        } else {
            val updated = runner.write { store.rebaseMainCurrency(target.code, resolved, zoneId()) }
            emit(MainCurrencyChange.Done(updated.toInt(), target))
        }
    }

    private suspend fun rateForRebase(
        need: RateNeed,
        target: Currency,
        manual: String?,
        batch: FetchBatch,
    ): ExchangeRate? = if (manual != null) {
        ExchangeRate(manual.trim(), RateOrigin.Manual, need.date)
    } else {
        val from = runner.call { currencies.of(need.currencyCode) }
        (resolve(from, target, need.date, batch) as? RateResolution.Resolved)?.rate
    }

    private suspend fun resolve(from: Currency, to: Currency, date: LocalDate, batch: FetchBatch): RateResolution {
        if (from.code == to.code) return RateResolution.Same
        val cached = runner.call { store.storedRate(from.code, to.code, date.toString())?.toDomain() }
        val fetched =
            if (cached == null || cached.source == RateOrigin.EcbProvisional) {
                fetchOrNull(from, to, date, batch)?.also { rate ->
                    runner.write { store.rememberRate(from.code, to.code, rate.toInput()) }
                }
            } else {
                null
            }
        val known = fetched ?: cached
        return if (known != null) {
            RateResolution.Resolved(known)
        } else {
            RateResolution.NeedsManualRate(runner.call { store.latestRate(from.code, to.code)?.toDomain() })
        }
    }

    private suspend fun fetchOrNull(from: Currency, to: Currency, date: LocalDate, batch: FetchBatch): ExchangeRate? {
        if (batch.offline || !canFetch(from, to)) return null
        val today = runner.call { today() }
        return try {
            val fetched = rateSource.fetch(from.code, to.code, date)
            ExchangeRate(fetched.rate, RateRules.originOf(date, fetched.publishedOn, today), date)
        } catch (error: DomainError.Network) {
            if (error.transient) batch.offline = true
            runner.log.record(
                LogLevel.Warn,
                RateConstants.LOG_SERVICE,
                RateConstants.FETCH_FAILED_EVENT,
                mapOf(
                    RateConstants.FROM_FIELD to from.code,
                    RateConstants.TO_FIELD to to.code,
                    RateConstants.CAUSE_FIELD to (error.cause?.javaClass?.simpleName ?: RateConstants.NO_CAUSE),
                    RateConstants.CODE_FIELD to error.code.logName(),
                ),
            )
            null
        }
    }

    private suspend fun canFetch(from: Currency, to: Currency): Boolean =
        from.onlineRates && to.onlineRates && onlineAllowed()

    private suspend fun onlineAllowed(): Boolean = runner.call {
        PreferenceCodec.decodeBoolean(appStateValues()[PreferenceKeys.ONLINE_RATES], Preferences().onlineRates)
    }
}

private class FetchBatch {
    var offline: Boolean = false
}
