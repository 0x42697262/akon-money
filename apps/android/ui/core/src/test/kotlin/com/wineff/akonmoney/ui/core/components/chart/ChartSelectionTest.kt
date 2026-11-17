package com.wineff.akonmoney.ui.core.components.chart

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ChartSelectionTest {
    private val keys = listOf("2026-09", "2026-10", "2026-11")

    @Test
    fun `tapping a bar selects it and tapping it again clears`() {
        assertEquals("2026-10", ChartSelection.tap(null, "2026-10"))
        assertEquals("2026-11", ChartSelection.tap("2026-10", "2026-11"))
        assertNull(ChartSelection.tap("2026-10", "2026-10"))
    }

    @Test
    fun `tapping outside the bars clears`() {
        assertNull(ChartSelection.tap("2026-10", null))
    }

    @Test
    fun `scrubbing selects whatever bar is under the finger`() {
        assertEquals("2026-10", ChartSelection.scrub("2026-09", "2026-10"))
        assertEquals("2026-09", ChartSelection.scrub("2026-09", null))
    }

    @Test
    fun `a slot chart maps x to the bar under it and clamps the edges`() {
        assertEquals(0, ChartSelection.slotAt(10f, 300f, keys.size))
        assertEquals(1, ChartSelection.slotAt(150f, 300f, keys.size))
        assertEquals(2, ChartSelection.slotAt(299f, 300f, keys.size))
        assertEquals(2, ChartSelection.slotAt(400f, 300f, keys.size))
        assertEquals(0, ChartSelection.slotAt(-5f, 300f, keys.size))
        assertNull(ChartSelection.slotAt(10f, 300f, 0))
    }

    @Test
    fun `a line chart maps x to the nearest point`() {
        assertEquals(0, ChartSelection.pointAt(40f, 300f, 4))
        assertEquals(1, ChartSelection.pointAt(60f, 300f, 4))
        assertEquals(3, ChartSelection.pointAt(290f, 300f, 4))
        assertEquals(0, ChartSelection.pointAt(100f, 300f, 1))
        assertNull(ChartSelection.pointAt(100f, 300f, 0))
    }
}
