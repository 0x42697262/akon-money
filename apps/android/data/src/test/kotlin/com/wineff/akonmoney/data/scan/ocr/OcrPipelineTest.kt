package com.wineff.akonmoney.data.scan.ocr

import org.junit.Test
import java.io.File
import javax.imageio.ImageIO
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
        val engine = OcrEngine({ name -> models.resolve(name).readBytes() })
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
}
