package com.wineff.akonmoney.ui.feature.insights.impulse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CHAR_WIDTH = 10f
private const val NBSP = '\u00A0'

class ImpulseLabelsTest {
    private val full = listOf("Night", "Morning", "Afternoon", "Evening")
    private val short = listOf("Night", "Morn.", "Aft.", "Eve.")
    private val width: (String) -> Float = { it.length * CHAR_WIDTH }

    @Test
    fun `the heat headers keep their full names at full size when they fit`() {
        assertEquals(HeaderFit(full, 1f), fitHeaders(full, short, 9 * CHAR_WIDTH, width))
    }

    @Test
    fun `the heat headers switch to the short names at full size before they shrink`() {
        assertEquals(HeaderFit(short, 1f), fitHeaders(full, short, 8 * CHAR_WIDTH, width))
        val shrunk = fitHeaders(full, short, 4 * CHAR_WIDTH, width)
        assertEquals(short, shrunk.labels)
        assertEquals(0.8f, shrunk.scale, 1e-6f)
    }

    @Test
    fun `the day part legend can only break after a separator, so no line starts with one`() {
        val line = joinUnbroken(listOf("Night 0–6", "Morning 6–12", "Afternoon 12–18"))
        assertEquals("Night${NBSP}0–\u20606$NBSP· Morning${NBSP}6–\u206012$NBSP· Afternoon${NBSP}12–\u206018", line)
        val pieces = line.split(' ')
        assertTrue(pieces.drop(1).none { it.startsWith("·") }, line)
        assertTrue(pieces.dropLast(1).all { it.endsWith("·") }, line)
    }
}
