package com.wineff.akonmoney.ui.core.components.chart

import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val KEYS = listOf("2026-09", "2026-10", "2026-11")

class BarSelectionTest {
    @Test
    fun `multi-select taps toggle bars in and out of the selection`() {
        val one = BarSelection().tap("2026-10", ChartSelectMode.Multi)
        val two = one.tap("2026-09", ChartSelectMode.Multi)
        assertEquals(setOf("2026-10", "2026-09"), two.included)
        assertEquals(setOf("2026-09"), two.tap("2026-10", ChartSelectMode.Multi).included)
        assertTrue(two.excluded.isEmpty())
        assertTrue(two.tap("2026-10", ChartSelectMode.Multi).tap("2026-09", ChartSelectMode.Multi).isEmpty)
    }

    @Test
    fun `include exclude taps cycle include, exclude, off`() {
        val included = BarSelection().tap("2026-10", ChartSelectMode.Tri)
        assertEquals(BarState.Included, included.stateOf("2026-10"))
        val excluded = included.tap("2026-10", ChartSelectMode.Tri)
        assertEquals(BarState.Excluded, excluded.stateOf("2026-10"))
        assertEquals(BarState.Off, excluded.tap("2026-10", ChartSelectMode.Tri).stateOf("2026-10"))
        assertTrue(excluded.tap("2026-10", ChartSelectMode.Tri).isEmpty)
    }

    @Test
    fun `the effective keys are the union of included bars minus excluded ones`() {
        assertNull(BarSelection().effective(KEYS))
        val two = BarSelection(included = setOf("2026-09", "2026-11"))
        assertEquals(listOf("2026-09", "2026-11"), two.effective(KEYS))
        assertEquals(listOf("2026-09", "2026-10"), BarSelection(excluded = setOf("2026-11")).effective(KEYS))
        assertEquals(
            listOf("2026-09"),
            BarSelection(included = setOf("2026-09", "2026-11"), excluded = setOf("2026-11")).effective(KEYS),
        )
    }

    @Test
    fun `switching to multi-select drops exclusions and keeps inclusions`() {
        val mixed = BarSelection(included = setOf("2026-09"), excluded = setOf("2026-11"))
        assertEquals(
            BarSelection(included = setOf("2026-09")),
            mixed.tap("2026-10", ChartSelectMode.Multi).let {
                it.copy(included = it.included - "2026-10")
            },
        )
    }

    @Test
    fun `scrubbing previews just the bar under the finger and clear empties everything`() {
        val mixed = BarSelection(included = setOf("2026-09"), excluded = setOf("2026-11"))
        assertEquals(BarSelection(included = setOf("2026-10")), mixed.scrub("2026-10"))
        assertEquals(mixed, mixed.scrub(null))
        assertTrue(mixed.clear().isEmpty)
    }

    @Test
    fun `selections survive a saved state round trip`() {
        val mixed = BarSelection(included = setOf("2026-09"), excluded = setOf("2026-11"))
        assertEquals(mixed, BarSelection.restore(mixed.save()))
        assertEquals(BarSelection(), BarSelection.restore(null))
    }
}
