package com.wineff.akonmoney.ui.feature.insights.impulse

private const val SPACE = " "
private const val NO_BREAK_SPACE = "\u00A0"
private const val EN_DASH = "–"
private const val EN_DASH_JOINED = "–\u2060"
private const val SEPARATOR = "\u00A0· "

internal data class HeaderFit(val labels: List<String>, val scale: Float)

internal fun fitHeaders(full: List<String>, short: List<String>, room: Float, widthOf: (String) -> Float): HeaderFit {
    val widestFull = full.maxOfOrNull(widthOf) ?: 0f
    val widestShort = short.maxOfOrNull(widthOf) ?: 0f
    return when {
        widestFull <= room -> HeaderFit(full, 1f)
        widestShort <= room || widestShort <= 0f -> HeaderFit(short, 1f)
        else -> HeaderFit(short, room / widestShort)
    }
}

internal fun joinUnbroken(items: List<String>): String =
    items.joinToString(SEPARATOR) { it.replace(SPACE, NO_BREAK_SPACE).replace(EN_DASH, EN_DASH_JOINED) }
