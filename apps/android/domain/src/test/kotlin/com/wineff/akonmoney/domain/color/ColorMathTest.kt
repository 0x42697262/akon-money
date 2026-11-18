package com.wineff.akonmoney.domain.color

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val CHANNEL_STEP = 17
private const val TOLERANCE = 0.001f
private val OLD_APP_PALETTE =
    listOf(
        "#FF9500",
        "#30B0C7",
        "#AF52DE",
        "#34C759",
        "#FF3B30",
        "#5856D6",
        "#A2845E",
        "#FF2D55",
        "#8E8E93",
        "#2B6FF0",
    )

class ColorMathTest {
    @Test
    fun `hex parsing accepts typed or pasted colors with or without the hash`() {
        assertEquals(Rgb(255, 149, 0), ColorMath.parseHex("#FF9500"))
        assertEquals(Rgb(255, 149, 0), ColorMath.parseHex("  ff9500 "))
        assertEquals(Rgb(43, 111, 240), ColorMath.parseHex("#2b6FF0\n"))
        assertNull(ColorMath.parseHex("#12AB"))
        assertNull(ColorMath.parseHex("#GGGGGG"))
        assertNull(ColorMath.parseHex("#FF95001"))
        assertNull(ColorMath.parseHex("##FF9500"))
        assertNull(ColorMath.parseHex("#+F9500"))
        assertNull(ColorMath.parseHex(""))
    }

    @Test
    fun `hex output is upper case with a hash and two digits per channel`() {
        assertEquals("#FF9500", ColorMath.hex(Rgb(255, 149, 0)))
        assertEquals("#000000", ColorMath.hex(Rgb(0, 0, 0)))
        assertEquals("#0A0B0C", ColorMath.hex(Rgb(10, 11, 12)))
    }

    @Test
    fun `channels clamp into range and hue wraps around the circle`() {
        assertEquals(Rgb(255, 0, 128), Rgb.clamped(300, -5, 128))
        val hsv = Hsv.clamped(-30f, 1.5f, -0.2f)
        assertEquals(330f, hsv.hue, TOLERANCE)
        assertEquals(1f, hsv.saturation, TOLERANCE)
        assertEquals(0f, hsv.value, TOLERANCE)
        assertEquals(0f, Hsv.clamped(360f, 1f, 1f).hue, TOLERANCE)
    }

    @Test
    fun `rgb converts to hue, saturation and brightness`() {
        assertHsv(Hsv(0f, 1f, 1f), ColorMath.hsv(Rgb(255, 0, 0)))
        assertHsv(Hsv(120f, 1f, 1f), ColorMath.hsv(Rgb(0, 255, 0)))
        assertHsv(Hsv(240f, 1f, 1f), ColorMath.hsv(Rgb(0, 0, 255)))
        assertHsv(Hsv(0f, 0f, 128f / 255f), ColorMath.hsv(Rgb(128, 128, 128)))
        assertHsv(Hsv(35.0588f, 1f, 1f), ColorMath.hsv(Rgb(255, 149, 0)))
    }

    @Test
    fun `hsv converts back to rounded rgb channels`() {
        assertEquals(Rgb(255, 128, 0), ColorMath.rgb(Hsv(30f, 1f, 1f)))
        assertEquals(Rgb(255, 0, 0), ColorMath.rgb(Hsv(360f, 1f, 1f)))
        assertEquals(Rgb(0, 0, 0), ColorMath.rgb(Hsv(200f, 1f, 0f)))
        assertEquals(Rgb(255, 255, 255), ColorMath.rgb(Hsv(200f, 0f, 1f)))
        assertEquals(Rgb(64, 0, 128), ColorMath.rgb(Hsv(270f, 1f, 128f / 255f)))
    }

    @Test
    fun `every color survives the hex, hsv and rgb round trip`() {
        OLD_APP_PALETTE.forEach { hex ->
            val rgb = checkNotNull(ColorMath.parseHex(hex))
            assertEquals(hex, ColorMath.hex(ColorMath.rgb(ColorMath.hsv(rgb))))
        }
        for (red in 0..255 step CHANNEL_STEP) {
            for (green in 0..255 step CHANNEL_STEP) {
                for (blue in 0..255 step CHANNEL_STEP) {
                    val rgb = Rgb(red, green, blue)
                    assertEquals(rgb, ColorMath.rgb(ColorMath.hsv(rgb)))
                    assertEquals(rgb, ColorMath.parseHex(ColorMath.hex(rgb)))
                }
            }
        }
    }

    @Test
    fun `pill text picks the side with more contrast`() {
        assertEquals(PillTone.Dark, ColorMath.pillTone(Rgb(255, 149, 0)))
        assertEquals(PillTone.Dark, ColorMath.pillTone(Rgb(48, 176, 199)))
        assertEquals(PillTone.Light, ColorMath.pillTone(Rgb(88, 86, 214)))
        assertEquals(PillTone.Dark, ColorMath.pillTone(Rgb(255, 255, 255)))
        assertEquals(PillTone.Light, ColorMath.pillTone(Rgb(0, 0, 0)))
    }

    @Test
    fun `the grid has a grey row and ten rows of twelve hues from dark to light`() {
        val grid = ColorMath.grid()
        assertEquals(ColorMath.GRID_ROWS + 1, grid.size)
        assertTrue(grid.all { it.size == ColorMath.GRID_COLUMNS })
        assertEquals(Rgb(255, 255, 255), grid.first().first())
        assertEquals(Rgb(0, 0, 0), grid.first().last())
        assertTrue(grid.first().all { it.red == it.green && it.green == it.blue })
        val hueRows = grid.drop(1)
        hueRows.forEach { row ->
            assertTrue(row[0].red >= row[0].green && row[0].red >= row[0].blue)
            assertEquals(120f, ColorMath.hsv(row[4]).hue, 1f)
            assertEquals(240f, ColorMath.hsv(row[8]).hue, 1f)
        }
        val firstColumn = hueRows.map { ColorMath.luminance(it[0]) }
        assertEquals(firstColumn.sorted(), firstColumn)
        assertEquals(grid.flatten().size, grid.flatten().toSet().size)
    }

    @Test
    fun `recent colors keep the newest six, once each, in upper case`() {
        val recent = listOf("#111111", "#222222", "#333333", "#444444", "#555555", "#666666")
        assertEquals(
            listOf("#ABCDEF", "#111111", "#222222", "#333333", "#444444", "#555555"),
            RecentColors.adding(recent, "#abcdef"),
        )
        assertEquals(
            listOf("#333333", "#111111", "#222222", "#444444", "#555555", "#666666"),
            RecentColors.adding(recent, " 333333 "),
        )
        assertEquals(recent, RecentColors.adding(recent, "#12AB"))
        assertEquals(listOf("#FF9500"), RecentColors.adding(emptyList(), "#ff9500"))
        assertEquals(RecentColors.MAX_COUNT, RecentColors.adding(recent, "#777777").size)
    }

    private fun assertHsv(expected: Hsv, actual: Hsv) {
        assertEquals(expected.hue, actual.hue, TOLERANCE * 10)
        assertEquals(expected.saturation, actual.saturation, TOLERANCE)
        assertEquals(expected.value, actual.value, TOLERANCE)
    }
}
