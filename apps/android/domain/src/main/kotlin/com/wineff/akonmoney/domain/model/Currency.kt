package com.wineff.akonmoney.domain.model

import java.time.LocalDate

data class Currency(val code: String, val symbol: String, val exponent: Int, val onlineRates: Boolean)

enum class RateOrigin {
    Same,
    Ecb,
    EcbProvisional,
    Manual,
}

data class ExchangeRate(val rate: String, val source: RateOrigin, val date: LocalDate)

data class SavedRate(val fromCode: String, val toCode: String, val rate: ExchangeRate)

data class RateNeed(val currencyCode: String, val date: LocalDate)

sealed interface RateResolution {
    data object Same : RateResolution

    data class Resolved(val rate: ExchangeRate) : RateResolution

    data class NeedsManualRate(val lastKnown: ExchangeRate?) : RateResolution
}

sealed interface MainCurrencyChange {
    data class Resolving(val done: Int, val total: Int) : MainCurrencyChange

    data class NeedsManualRates(val missing: List<RateNeed>) : MainCurrencyChange

    data class Done(val updated: Int, val currency: Currency) : MainCurrencyChange
}
