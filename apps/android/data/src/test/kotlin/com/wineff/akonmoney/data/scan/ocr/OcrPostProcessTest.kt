package com.wineff.akonmoney.data.scan.ocr

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OcrPostProcessTest {
    private fun map(width: Int, height: Int, vararg boxes: IntArray): FloatArray {
        val out = FloatArray(width * height)
        for ((left, top, right, bottom) in boxes) {
            for (y in top..bottom) for (x in left..right) out[y * width + x] = 0.9f
        }
        return out
    }

    @Test
    fun `two text blobs become two grown boxes in reading order, scaled to the image`() {
        val probability = map(64, 32, intArrayOf(40, 4, 60, 10), intArrayOf(4, 4, 30, 10), intArrayOf(4, 20, 50, 26))
        val quads = TextBoxes().boxes(probability, 64, 32, 128, 64)
        assertEquals(3, quads.size)
        val lefts = quads.map { it.corners[0].x }
        assertTrue(lefts[0] < lefts[1], "same line left to right: $lefts")
        assertTrue(quads[2].corners[0].y > quads[0].corners[0].y + 20, "the second line comes last: $quads")
        val first = quads[0].corners
        assertTrue(first[0].x < 8 && first[1].x > 60, "the box grew by the unclip distance and doubled: $first")
    }

    @Test
    fun `weak or tiny blobs are dropped`() {
        val faint = FloatArray(64 * 32) { 0.35f }
        assertTrue(TextBoxes().boxes(faint, 64, 32, 64, 32).isEmpty(), "a blob under the box threshold")
        val dot = map(64, 32, intArrayOf(10, 10, 11, 11))
        assertTrue(TextBoxes().boxes(dot, 64, 32, 64, 32).isEmpty(), "a blob under the minimum size")
    }

    @Test
    fun `the detector input keeps a short side of at least 960 and multiples of 32`() {
        assertEquals(960 to 1728, TextBoxes().detectorSize(500, 900))
        assertEquals(1504 to 2016, TextBoxes().detectorSize(1500, 2000))
    }

    @Test
    fun `a tall narrow crop is capped at 4000 px on its long side`() {
        for ((width, height) in listOf(474 to 2000, 267 to 2000, 200 to 2000, 2000 to 120)) {
            val (detectorWidth, detectorHeight) = TextBoxes().detectorSize(width, height)
            assertTrue(maxOf(detectorWidth, detectorHeight) <= 4000, "$width×$height → $detectorWidth×$detectorHeight")
            assertEquals(0, detectorWidth % TextBoxes.STRIDE)
        }
        assertEquals(544 to 4000, TextBoxes().detectorSize(267, 2000))
    }

    @Test
    fun `the detector input is ImageNet-normalized on BGR planes`() {
        val red = -0x10000
        val buffer = Tensors.detector(RgbImage(1, 1, intArrayOf(red)))
        val blue = buffer.get(0)
        val green = buffer.get(1)
        val redPlane = buffer.get(2)
        assertEquals((0f - 0.485f) / 0.229f, blue, 1e-4f)
        assertEquals((0f - 0.456f) / 0.224f, green, 1e-4f)
        assertEquals((1f - 0.406f) / 0.225f, redPlane, 1e-4f)
    }

    @Test
    fun `ctc decoding drops blanks and repeats and averages the kept scores`() {
        val decoder = CtcDecoder(listOf("A", "B", "₱"))
        val text = decoder.decode(
            intArrayOf(0, 1, 1, 0, 1, 2, 3, 4),
            floatArrayOf(1f, 0.9f, 0.8f, 1f, 0.7f, 0.6f, 0.5f, 0.4f),
        )
        assertEquals("AAB₱ ", text.text)
        assertEquals((0.9 + 0.7 + 0.6 + 0.5 + 0.4) / 5, text.score, 1e-6)
        assertEquals(5, decoder.size)
    }

    @Test
    fun `min area rect of a tilted bar has its true sides`() {
        val points = (0..40).flatMap { step ->
            (0..4).map { across ->
                Point(
                    step + across * -0.2,
                    step * 0.2 + across.toDouble(),
                )
            }
        }
        val rect = MinAreaRect.of(points)!!
        assertTrue(rect.shortSide in 3.5..4.5, "short side ${rect.shortSide}")
        assertTrue(rect.width.coerceAtLeast(rect.height) in 40.0..42.5, "long side ${rect.width} ${rect.height}")
    }

    @Test
    fun `the clockwise order starts at the top left`() {
        val ordered = TextBoxes.orderedClockwise(
            listOf(Point(10.0, 9.0), Point(0.0, 0.0), Point(0.0, 9.0), Point(10.0, 0.0)),
        )
        assertEquals(listOf(Point(0.0, 0.0), Point(10.0, 0.0), Point(10.0, 9.0), Point(0.0, 9.0)), ordered)
    }
}
