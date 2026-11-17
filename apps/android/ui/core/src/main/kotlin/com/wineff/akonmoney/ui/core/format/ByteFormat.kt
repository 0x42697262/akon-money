package com.wineff.akonmoney.ui.core.format

import java.math.BigDecimal
import java.math.RoundingMode

private const val BYTE_STEP = 1_024L
private const val BYTE_DECIMALS = 1
private val BYTE_UNITS = listOf("B", "KB", "MB", "GB")

fun formatBytes(bytes: Long): String {
    var value = BigDecimal.valueOf(bytes.coerceAtLeast(0))
    var unit = 0
    val step = BigDecimal.valueOf(BYTE_STEP)
    while (value >= step && unit < BYTE_UNITS.lastIndex) {
        value = value.divide(step)
        unit += 1
    }
    val rounded = value.setScale(if (unit == 0) 0 else BYTE_DECIMALS, RoundingMode.HALF_UP).stripTrailingZeros()
    return "${rounded.toPlainString()} ${BYTE_UNITS[unit]}"
}
