package com.wineff.akonmoney.ui.core.format

import com.wineff.akonmoney.domain.model.Currency
import java.math.BigDecimal
import java.math.RoundingMode

fun Currency.format(): CurrencyFormat = CurrencyFormat(symbol = symbol, exponent = exponent)

fun majorToMinor(amount: Double, exponent: Int): Long =
    BigDecimal.valueOf(amount).setScale(exponent, RoundingMode.HALF_UP).unscaledValue().toLong()

fun formatMajor(amount: Double, currency: CurrencyFormat, mode: FractionMode = FractionMode.Never): String =
    formatMoney(majorToMinor(amount, currency.exponent), currency, mode)

fun minorToInput(minor: Long, exponent: Int): String =
    BigDecimal.valueOf(minor, exponent).stripTrailingZeros().toPlainString()

fun minorToFixedInput(minor: Long, exponent: Int): String = BigDecimal.valueOf(minor, exponent).toPlainString()

fun formatCompact(amount: Double): String {
    val whole = BigDecimal.valueOf(amount).setScale(0, RoundingMode.HALF_UP)
    if (whole < BigDecimal.valueOf(FormatConstants.COMPACT_THOUSAND)) return whole.toPlainString()
    val thousands =
        whole
            .divide(BigDecimal.valueOf(FormatConstants.COMPACT_THOUSAND))
            .setScale(FormatConstants.COMPACT_DECIMALS, RoundingMode.HALF_UP)
            .stripTrailingZeros()
            .toPlainString()
    return "$thousands${FormatConstants.COMPACT_THOUSAND_SUFFIX}"
}
