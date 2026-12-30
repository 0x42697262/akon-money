package com.wineff.akonmoney.data.scan.ocr

import org.junit.Test
import kotlin.test.assertEquals

class ImageOpsTest {
    private fun gradient(width: Int, height: Int) = RgbImage(
        width,
        height,
        IntArray(width * height) { index ->
            -0x1000000 or ((index % width) * 10 shl 16) or
                ((index / width) * 10)
        },
    )

    @Test
    fun `a warp onto the image's own corners is the identity`() {
        val image = gradient(8, 6)
        val corners = listOf(Point(0.0, 0.0), Point(8.0, 0.0), Point(8.0, 6.0), Point(0.0, 6.0))
        assertEquals(image.pixels.toList(), image.warped(corners, 8, 6).pixels.toList())
    }

    @Test
    fun `quarter turns move the corners clockwise and four turns are the identity`() {
        val image = gradient(3, 2)
        val turned = image.rotatedQuarterTurns(1)
        assertEquals(2, turned.width)
        assertEquals(3, turned.height)
        assertEquals(image.pixels[0], turned.pixels[1])
        assertEquals(image.pixels.toList(), image.rotatedQuarterTurns(4).pixels.toList())
        assertEquals(image.pixels.toList(), turned.rotatedQuarterTurns(-1).pixels.toList())
    }

    @Test
    fun `crop corners chosen on a turned photo map back to the stored photo`() {
        assertEquals(Point(50.0, 200.0), WorkingImage.toPixels(Point(0.0, 0.5), 100, 200, 1))
        assertEquals(Point(100.0, 200.0), WorkingImage.toPixels(Point(0.0, 0.0), 100, 200, 2))
        assertEquals(Point(25.0, 0.0), WorkingImage.toPixels(Point(0.0, 0.75), 100, 200, 3))
    }

    @Test
    fun `the working image keeps the crop's aspect and caps the long side`() {
        val image = gradient(40, 80)
        val corners = listOf(Point(0.0, 0.0), Point(1.0, 0.0), Point(1.0, 1.0), Point(0.0, 1.0))
        val working = WorkingImage.of(image, corners, 0)
        assertEquals(40 to 80, working.width to working.height)
        val wide = RgbImage(4000, 1000, IntArray(4_000_000))
        val capped = WorkingImage.of(wide, corners, 0)
        assertEquals(2000 to 500, capped.width to capped.height)
    }
}
