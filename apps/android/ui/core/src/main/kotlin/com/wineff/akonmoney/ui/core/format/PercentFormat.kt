package com.wineff.akonmoney.ui.core.format

import java.math.BigDecimal
import java.math.RoundingMode

fun formatSignedPercent(ratio: Double): String {
    val percent =
        BigDecimal
            .valueOf(ratio)
            .movePointRight(FormatConstants.PERCENT_SCALE)
            .setScale(0, RoundingMode.HALF_UP)
    val sign =
        when (percent.signum()) {
            1 -> FormatConstants.PLUS_SIGN.toString()
            -1 -> FormatConstants.MINUS_SIGN.toString()
            else -> ""
        }
    return "$sign${percent.abs().toPlainString()}${FormatConstants.PERCENT_SIGN}"
}
