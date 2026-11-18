package com.wineff.akonmoney.domain.color

import java.util.Locale
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private const val CHANNEL_MAX = 255
private const val CHANNEL_MAX_FLOAT = 255f
private const val FULL_TURN = 360f
private const val SEXTANT = 60f
private const val SEXTANT_COUNT = 6
private const val HUE_SPAN = 2f
private const val GREEN_OFFSET = 2f
private const val BLUE_OFFSET = 4f
private const val HEX_PREFIX = "#"
private const val HEX_DIGITS = 6
private const val HEX_RADIX = 16
private const val HEX_FORMAT = "#%02X%02X%02X"
private const val RED_SHIFT = 16
private const val GREEN_SHIFT = 8
private const val BYTE_MASK = 0xFF
private const val LINEAR_THRESHOLD = 0.04045
private const val LINEAR_SCALE = 12.92
private const val GAMMA_OFFSET = 0.055
private const val GAMMA_SCALE = 1.055
private const val GAMMA = 2.4
private const val RED_WEIGHT = 0.2126
private const val GREEN_WEIGHT = 0.7152
private const val BLUE_WEIGHT = 0.0722
private const val CONTRAST_OFFSET = 0.05
private const val DARK_TEXT_CHANNEL = 0x11

data class Rgb(val red: Int, val green: Int, val blue: Int) {
    companion object {
        fun clamped(red: Int, green: Int, blue: Int): Rgb = Rgb(channel(red), channel(green), channel(blue))

        private fun channel(value: Int): Int = value.coerceIn(0, CHANNEL_MAX)
    }
}

data class Hsv(val hue: Float, val saturation: Float, val value: Float) {
    companion object {
        fun clamped(hue: Float, saturation: Float, value: Float): Hsv =
            Hsv(((hue % FULL_TURN) + FULL_TURN) % FULL_TURN, saturation.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
    }
}

enum class PillTone { Light, Dark }

object ColorMath {
    const val GRID_ROWS = 10
    const val GRID_COLUMNS = 12

    private val LightText = Rgb(CHANNEL_MAX, CHANNEL_MAX, CHANNEL_MAX)
    private val DarkText = Rgb(DARK_TEXT_CHANNEL, DARK_TEXT_CHANNEL, DARK_TEXT_CHANNEL)
    private val SEXTANT_CHANNELS: List<List<Int>> =
        listOf(listOf(0, 1, 2), listOf(1, 0, 2), listOf(2, 0, 1), listOf(2, 1, 0), listOf(1, 2, 0), listOf(0, 2, 1))

    fun parseHex(text: String): Rgb? {
        val digits = text.trim().removePrefix(HEX_PREFIX)
        if (digits.length != HEX_DIGITS || !digits.all { it.digitToIntOrNull(HEX_RADIX) != null }) return null
        val packed = digits.toInt(HEX_RADIX)
        return Rgb(packed shr RED_SHIFT and BYTE_MASK, packed shr GREEN_SHIFT and BYTE_MASK, packed and BYTE_MASK)
    }

    fun hex(rgb: Rgb): String = String.format(Locale.ROOT, HEX_FORMAT, rgb.red, rgb.green, rgb.blue)

    fun hsv(rgb: Rgb): Hsv {
        val red = rgb.red / CHANNEL_MAX_FLOAT
        val green = rgb.green / CHANNEL_MAX_FLOAT
        val blue = rgb.blue / CHANNEL_MAX_FLOAT
        val max = maxOf(red, green, blue)
        val delta = max - minOf(red, green, blue)
        val sextant =
            when {
                delta == 0f -> 0f
                max == red -> (green - blue) / delta
                max == green -> (blue - red) / delta + GREEN_OFFSET
                else -> (red - green) / delta + BLUE_OFFSET
            }
        val saturation = if (max == 0f) 0f else delta / max
        return Hsv.clamped(sextant * SEXTANT, saturation, max)
    }

    fun rgb(hsv: Hsv): Rgb {
        val clamped = Hsv.clamped(hsv.hue, hsv.saturation, hsv.value)
        val chroma = clamped.value * clamped.saturation
        return fromChroma(clamped.hue, chroma, clamped.value - chroma)
    }

    fun hsl(hue: Float, saturation: Float, lightness: Float): Rgb {
        val chroma = (1f - abs(2f * lightness - 1f)) * saturation
        return fromChroma(hue, chroma, lightness - chroma / 2f)
    }

    fun luminance(rgb: Rgb): Double =
        RED_WEIGHT * linear(rgb.red) + GREEN_WEIGHT * linear(rgb.green) + BLUE_WEIGHT * linear(rgb.blue)

    fun pillTone(rgb: Rgb): PillTone {
        val background = luminance(rgb)
        val light = contrast(background, luminance(LightText))
        val dark = contrast(background, luminance(DarkText))
        return if (light > dark) PillTone.Light else PillTone.Dark
    }

    fun grid(): List<List<Rgb>> {
        val greys =
            (0 until GRID_COLUMNS).map { column ->
                val level = (CHANNEL_MAX * (GRID_COLUMNS - 1 - column) / (GRID_COLUMNS - 1f)).roundToInt()
                Rgb(level, level, level)
            }
        val hues =
            (0 until GRID_ROWS).map { row ->
                val lightness = (row + 1f) / (GRID_ROWS + 1f)
                (0 until GRID_COLUMNS).map { column -> hsl(column * FULL_TURN / GRID_COLUMNS, 1f, lightness) }
            }
        return listOf(greys) + hues
    }

    private fun fromChroma(hue: Float, chroma: Float, match: Float): Rgb {
        val wrapped = ((hue % FULL_TURN) + FULL_TURN) % FULL_TURN / SEXTANT
        val second = chroma * (1f - abs(wrapped % HUE_SPAN - 1f))
        val parts = listOf(chroma, second, 0f)
        val (red, green, blue) = SEXTANT_CHANNELS[wrapped.toInt() % SEXTANT_COUNT].map { parts[it] + match }
        return Rgb.clamped(scaled(red), scaled(green), scaled(blue))
    }

    private fun scaled(fraction: Float): Int = (fraction * CHANNEL_MAX_FLOAT).roundToInt()

    private fun linear(channel: Int): Double {
        val fraction = channel / CHANNEL_MAX.toDouble()
        return if (fraction <= LINEAR_THRESHOLD) {
            fraction / LINEAR_SCALE
        } else {
            ((fraction + GAMMA_OFFSET) / GAMMA_SCALE).pow(GAMMA)
        }
    }

    private fun contrast(first: Double, second: Double): Double =
        (maxOf(first, second) + CONTRAST_OFFSET) / (minOf(first, second) + CONTRAST_OFFSET)
}

object RecentColors {
    const val MAX_COUNT = 6

    fun adding(recent: List<String>, hex: String): List<String> {
        val color = ColorMath.parseHex(hex)?.let(ColorMath::hex) ?: return recent
        return (listOf(color) + recent.filterNot { it.equals(color, ignoreCase = true) }).take(MAX_COUNT)
    }
}
