package com.wineff.akonmoney.ui.core.format

import java.math.BigDecimal
import java.math.RoundingMode

data class CurrencyFormat(val symbol: String, val exponent: Int)

enum class FractionMode { Auto, Always, Never }

fun formatMoney(minor: Long, currency: CurrencyFormat, mode: FractionMode = FractionMode.Auto): String {
    val exact = BigDecimal.valueOf(minor, currency.exponent)
    val value = if (mode == FractionMode.Never) exact.setScale(0, RoundingMode.HALF_UP) else exact
    val digits = value.abs().toPlainString()
    val whole = digits.substringBefore(FormatConstants.DECIMAL_SEPARATOR)
    val fraction = digits.substringAfter(FormatConstants.DECIMAL_SEPARATOR, missingDelimiterValue = "")
    val showFraction =
        when (mode) {
            FractionMode.Never -> false
            FractionMode.Always -> fraction.isNotEmpty()
            FractionMode.Auto -> fraction.any { it != '0' }
        }
    return buildString {
        if (value.signum() < 0) append(FormatConstants.MINUS_SIGN)
        append(currency.symbol)
        append(groupThousands(whole))
        if (showFraction) {
            append(FormatConstants.DECIMAL_SEPARATOR)
            append(fraction)
        }
    }
}

private fun groupThousands(digits: String): String = digits
    .reversed()
    .chunked(FormatConstants.GROUP_SIZE)
    .joinToString(FormatConstants.GROUP_SEPARATOR.toString())
    .reversed()
