package com.wineff.akonmoney.ui.feature.scan.review

import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import java.time.LocalDate
import java.time.LocalTime

internal fun SavedRow.merged(result: DraftResult, custom: String?, seeded: LocalTime?, today: LocalDate): SavedRow {
    val code = result.seed.currencyCode ?: currencyCode
    val edited =
        copy(
            customNote = custom,
            amountMinor = result.amountMinor,
            currencyCode = code,
            date = result.seed.date ?: date,
            time = result.seed.time?.takeIf { it != seeded } ?: time,
            tagIds = ArrayList(result.seed.tagIds),
            suggested = suggested && result.seed.tagIds == tagIds.toList(),
            included = true,
        )
    return when {
        moneyChanged(code, result, today) -> edited.inCurrency(code, result.amountMinor).withRate(result.rate)
        exactRate != null -> edited
        else -> edited.withRate(result.rate)
    }
}

private fun SavedRow.moneyChanged(code: String, result: DraftResult, today: LocalDate): Boolean {
    val exact = exactRate?.let { ExchangeRate(it, RateOrigin.Manual, date ?: today) }
    val typed = result.rate?.takeIf { it.source == RateOrigin.Manual }
    val rateChanged = typed != null && typed != exact
    return amountMinor != result.amountMinor || code != currencyCode || rateChanged
}

internal fun SavedRow.checked(plausible: Boolean): SavedRow =
    if (plausible) copy(candidate = false) else copy(candidate = false, mainAmountMinor = null, exactRate = null)
