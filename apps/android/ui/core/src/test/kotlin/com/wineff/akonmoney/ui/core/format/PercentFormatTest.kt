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

    @Test
    fun `unsigned percents drop the sign and round halves away from zero`() {
        assertEquals("3%", formatUnsignedPercent(0.025))
        assertEquals("3%", formatUnsignedPercent(-0.025))
        assertEquals("140%", formatUnsignedPercent(1.4))
    }

    @Test
    fun `a ratio under half a percent rounds to zero percent`() {
        assertEquals(listOf(true, true, false), listOf(0.004, -0.004, 0.005).map(::roundsToZeroPercent))
    }

    @Test
    fun `ratios keep the asked number of decimals`() {
        assertEquals("1.25", formatRatio(1.245, 2))
        assertEquals("0.80", formatRatio(0.8, 2))
    }

    @Test
    fun `decimal percents keep the given decimals and drop trailing zeros`() {
        assertEquals("6.3%", formatPercent(0.063, 1))
        assertEquals("2%", formatPercent(0.02, 1))
        assertEquals("7.5%", formatPercent(0.075, 1))
        assertEquals("0%", formatPercent(0.0, 1))
        assertEquals("60%", formatPercent(0.6, 1))
        assertEquals("12.35%", formatPercent(0.123_45, 2))
    }

    @Test
    fun `decimal percents round halves away from zero`() {
        assertEquals("2.3%", formatPercent(0.022_5, 1))
        assertEquals("\u22122.3%", formatPercent(-0.022_5, 1))
        assertEquals("3%", formatPercent(0.025, 0))
    }

    @Test
    fun `percent points round their own decimal ties half away from zero`() {
        assertEquals("8.4%", formatPercentPoints(8.35, 1))
        assertEquals("28.8%", formatPercentPoints(28.75, 1))
        assertEquals("0.4%", formatPercentPoints(0.35, 1))
        assertEquals("9.5%", formatPercentPoints(9.45, 1))
        assertEquals("11%", formatPercentPoints(10.95, 1))
    }

    @Test
    fun `percent points drop trailing zeros and use a true minus sign`() {
        assertEquals("5%", formatPercentPoints(5.0, 1))
        assertEquals("100%", formatPercentPoints(100.0, 1))
        assertEquals("0%", formatPercentPoints(0.0, 1))
        assertEquals("\u22122.5%", formatPercentPoints(-2.45, 1))
    }
}
