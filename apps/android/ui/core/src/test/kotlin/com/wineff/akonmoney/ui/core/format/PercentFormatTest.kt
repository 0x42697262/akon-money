package com.wineff.akonmoney.ui.core.format

import kotlin.test.Test
import kotlin.test.assertEquals

class PercentFormatTest {
    @Test
    fun `positive ratios get a plus sign`() {
        assertEquals("+8%", formatSignedPercent(0.08))
        assertEquals("+32%", formatSignedPercent(0.32))
    }

    @Test
    fun `negative ratios use a true minus sign`() {
        assertEquals("\u221211%", formatSignedPercent(-0.11))
        assertEquals("\u221224%", formatSignedPercent(-0.24))
    }

    @Test
    fun `zero has no sign`() {
        assertEquals("0%", formatSignedPercent(0.0))
        assertEquals("0%", formatSignedPercent(0.004))
        assertEquals("0%", formatSignedPercent(-0.004))
    }

    @Test
    fun `halves round away from zero`() {
        assertEquals("+3%", formatSignedPercent(0.025))
        assertEquals("\u22123%", formatSignedPercent(-0.025))
    }

    @Test
    fun `large ratios`() {
        assertEquals("+250%", formatSignedPercent(2.5))
    }
}
