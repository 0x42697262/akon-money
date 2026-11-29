package com.wineff.akonmoney.ui.core.components.chart

import kotlin.test.Test
import kotlin.test.assertEquals

class MultiLineScaleTest {
    @Test
    fun `the axis top is the next round step above the largest value`() {
        assertEquals(1_000.0, MultiLineScale.niceTop(930.0))
        assertEquals(480.0, MultiLineScale.niceTop(410.0))
        assertEquals(4_000.0, MultiLineScale.niceTop(4_000.0))
        assertEquals(24_000.0, MultiLineScale.niceTop(20_250.0))
    }

    @Test
    fun `an empty or zero chart still gets a usable axis`() {
        assertEquals(1.0, MultiLineScale.niceTop(0.0))
        assertEquals(1.0, MultiLineScale.niceTop(-3.0))
        assertEquals(1.0, MultiLineScale.niceTop(Double.NaN))
    }
}
