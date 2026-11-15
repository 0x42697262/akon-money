package com.wineff.akonmoney.ui.feature.history

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AmountScaleTest {
    @Test
    fun `slider positions grow quadratically and round to whole units`() {
        assertEquals(0L, amountAt(0f, 500_000, 2))
        assertEquals(125_000L, amountAt(0.5f, 500_000, 2))
        assertEquals(500_000L, amountAt(1f, 500_000, 2))
        assertEquals(5_000L, amountAt(0.1f, 500_000, 2))
        assertNull(amountAt(0.5f, 0, 2))
    }

    @Test
    fun `positions invert amounts and fall back when unset`() {
        assertEquals(0.5f, positionOf(125_000, 500_000, 0f))
        assertEquals(1f, positionOf(null, 500_000, 1f))
        assertEquals(0f, positionOf(null, 500_000, 0f))
    }
}
