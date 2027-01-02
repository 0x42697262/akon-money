package com.wineff.akonmoney.data.scan.ocr

import ai.onnxruntime.OrtEnvironment
import com.wineff.akonmoney.domain.model.OcrModel
import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OcrPipelineTest {
    private val models = File(System.getProperty("akon.ocrModels") ?: error("akon.ocrModels not set"))
    private val sample = File("src/main/assets/scan/sample-receipt.jpg")

    private fun image(): RgbImage {
        val decoded = ImageIO.read(sample)
        val pixels = decoded.getRGB(0, 0, decoded.width, decoded.height, null, 0, decoded.width)
        return RgbImage(decoded.width, decoded.height, pixels)
    }

    private fun read(variant: OcrVariant): List<String> {
        val engine =
            OcrEngine({ name -> models.resolve(name).readBytes() }, environment = OrtEnvironment::getEnvironment)
        try {
            val page = engine.read(image(), variant) {}
            return page.lines.map { it.text }
        } finally {
            engine.close()
        }
    }

    @Test
    fun `the small reader reads every amount and label of the synthetic sample`() {
        val texts = read(OcrVariant.Small)
        val joined = texts.joinToString("\n")
        val expectedTexts =
            listOf(
                "KUSINA VERDE",
                "CHKN ADOBO",
                "390.00",
                "LUMPIA",
                "134.00",
                "TOTAL",
                "1,234.00",
                "121.50",
                "12/28/2026",
            )
        for (expected in expectedTexts) {
            assertTrue(expected in joined, "missing $expected in\n$joined")
        }
        assertTrue(texts.size in 40..48, "one line per printed text box, ${texts.size}:\n$joined")
    }

    @Test
    fun `the tiny reader reads the totals of the synthetic sample`() {
        val joined = read(OcrVariant.Tiny).joinToString("\n")
        for (expected in listOf("TOTAL", "1,234.00", "390.00")) {
            assertTrue(expected in joined, "missing $expected in\n$joined")
        }
    }

    @Test
    fun `a very tall crop reads within the bounded detector input and the test heap`() {
        val width = 300
        val height = 2000
        val pixels =
            IntArray(width * height) { index ->
                val x = index % width
                val y = index / width
                if (y % STRIPE_PITCH < STRIPE_INK && x in STRIPE_LEFT until width - STRIPE_LEFT) INK else PAPER
            }
        val engine =
            OcrEngine({ name -> models.resolve(name).readBytes() }, environment = OrtEnvironment::getEnvironment)
        try {
            val page = engine.read(RgbImage(width, height, pixels), OcrVariant.Small) {}
            assertTrue(page.width == width && page.height == height)
        } finally {
            engine.close()
        }
    }

    @Test
    fun `a read reports its steps' times, the detector side, the model and the threads`() {
        var ticks = 0L
        val engine =
            OcrEngine(
                { name -> models.resolve(name).readBytes() },
                environment = OrtEnvironment::getEnvironment,
                nanos = { ticks.also { ticks += TICK } },
            )
        try {
            val stats = engine.read(image(), OcrVariant.Small) {}.stats
            assertEquals(OcrModel.Small, stats?.model)
            assertEquals(THREADS, stats?.threads)
            assertEquals(TICK / NANOS_PER_MILLI, stats?.detectMillis)
            assertEquals(TICK / NANOS_PER_MILLI, stats?.recognizeMillis)
            assertTrue((stats?.detectorSide ?: 0) in 1..DETECTOR_MAX, "${stats?.detectorSide}")
        } finally {
            engine.close()
        }
    }

    @Test
    fun `a released reader frees its models and loads them again for the next read`() {
        val engine =
            OcrEngine({ name -> models.resolve(name).readBytes() }, environment = OrtEnvironment::getEnvironment)
        try {
            engine.read(image(), OcrVariant.Tiny) {}
            assertTrue(engine.openSessions > 0)
            engine.release()
            assertEquals(0, engine.openSessions, "the models stay in native memory after the read")
            val again = engine.read(image(), OcrVariant.Tiny) {}.lines.joinToString("\n") { it.text }
            assertTrue("TOTAL" in again, again)
        } finally {
            engine.close()
        }
    }

    private companion object {
        const val TICK = 250_000_000L
        const val NANOS_PER_MILLI = 1_000_000L
        const val THREADS = 4
        const val DETECTOR_MAX = 2000
        const val STRIPE_PITCH = 40
        const val STRIPE_INK = 12
        const val STRIPE_LEFT = 30
        const val INK = -0xdddddd
        const val PAPER = -0x050506
    }
}
