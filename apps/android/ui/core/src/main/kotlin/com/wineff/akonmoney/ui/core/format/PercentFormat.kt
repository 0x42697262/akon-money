package com.wineff.akonmoney.ui.core.format

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

private fun wholePercent(ratio: Double): BigDecimal =
    BigDecimal.valueOf(ratio).movePointRight(FormatConstants.PERCENT_SCALE).setScale(0, RoundingMode.HALF_UP)

fun formatSignedPercent(ratio: Double): String {
    val percent = wholePercent(ratio)
    val sign =
        when (percent.signum()) {
            1 -> FormatConstants.PLUS_SIGN.toString()
            -1 -> FormatConstants.MINUS_SIGN.toString()
            else -> ""
        }
    return "$sign${percent.abs().toPlainString()}${FormatConstants.PERCENT_SIGN}"
}

fun formatUnsignedPercent(ratio: Double): String =
    "${wholePercent(abs(ratio)).toPlainString()}${FormatConstants.PERCENT_SIGN}"

fun roundsToZeroPercent(ratio: Double): Boolean = wholePercent(abs(ratio)).signum() == 0

fun formatPercent(ratio: Double, decimals: Int): String =
    decimalPercent(BigDecimal.valueOf(ratio).movePointRight(FormatConstants.PERCENT_SCALE), decimals)

fun formatPercentPoints(percent: Double, decimals: Int): String = decimalPercent(BigDecimal.valueOf(percent), decimals)

private fun decimalPercent(points: BigDecimal, decimals: Int): String {
    val percent = points.setScale(decimals, RoundingMode.HALF_UP)
    val sign = if (percent.signum() < 0) FormatConstants.MINUS_SIGN.toString() else ""
    return "$sign${percent.abs().stripTrailingZeros().toPlainString()}${FormatConstants.PERCENT_SIGN}"
}

fun formatRatio(ratio: Double, decimals: Int): String =
    BigDecimal.valueOf(ratio).setScale(decimals, RoundingMode.HALF_UP).toPlainString()
