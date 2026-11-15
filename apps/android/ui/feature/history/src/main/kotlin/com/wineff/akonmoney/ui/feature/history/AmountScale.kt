package com.wineff.akonmoney.ui.feature.history

import java.math.BigDecimal
import kotlin.math.roundToLong
import kotlin.math.sqrt

internal fun amountAt(position: Float, maxMinor: Long, exponent: Int): Long? {
    if (maxMinor <= 0) return null
    val unit = BigDecimal.ONE.movePointRight(exponent).toLong().coerceAtLeast(1)
    val raw = maxMinor * position.coerceIn(0f, 1f).toDouble().let { it * it }
    return ((raw / unit).roundToLong() * unit).coerceIn(0, maxMinor)
}

internal fun positionOf(minor: Long?, maxMinor: Long, fallback: Float): Float {
    if (minor == null || maxMinor <= 0) return fallback
    return sqrt(minor.toDouble() / maxMinor).toFloat().coerceIn(0f, 1f)
}
