package com.wineff.akonmoney.ui.core.components.chart

import java.time.YearMonth
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CHAR_WIDTH = 7f

class MonthAxisLabelsTest {
    private val width: (String) -> Float = { it.length * CHAR_WIDTH }

    private fun months(first: YearMonth, count: Int): List<YearMonth> = (0 until count).map {
        first.plusMonths(it.toLong())
    }

    @Test
    fun `full month names are used when every one fits its slot`() {
        val three = months(YearMonth.of(2026, 9), 3)
        assertEquals(
            listOf("September", "October", "November"),
            monthAxisLabels(three, Locale.US, slotWidth = 9 * CHAR_WIDTH, widthOf = width),
        )
    }

    @Test
    fun `three letters are used when one full name does not fit and never a single letter`() {
        val three = months(YearMonth.of(2026, 9), 3)
        assertEquals(
            listOf("Sep", "Oct", "Nov"),
            monthAxisLabels(three, Locale.US, slotWidth = 9 * CHAR_WIDTH - 1, widthOf = width),
        )
        val twelve = months(YearMonth.of(2025, 12), 12)
        val labels = monthAxisLabels(twelve, Locale.US, slotWidth = 3 * CHAR_WIDTH, widthOf = width)
        assertEquals(12, labels.size)
        assertTrue(labels.all { it != null && it.length == 3 }, labels.toString())
    }

    @Test
    fun `labels thin out from the newest month instead of getting shorter`() {
        val twelve = months(YearMonth.of(2025, 12), 12)
        val labels = monthAxisLabels(twelve, Locale.US, slotWidth = 3 * CHAR_WIDTH - 1, widthOf = width)
        assertEquals(listOf(null, "Jan", null, "Mar", null, "May", null, "Jul", null, "Sep", null, "Nov"), labels)
        val narrow = monthAxisLabels(twelve, Locale.US, slotWidth = CHAR_WIDTH, widthOf = width)
        assertEquals(listOf(2, 5, 8, 11), narrow.indices.filter { narrow[it] != null })
        assertTrue(narrow.filterNotNull().all { it.length == 3 })
    }

    @Test
    fun `a selected month keeps its label and its close neighbors give way`() {
        val twelve = months(YearMonth.of(2025, 12), 12)
        val october = 10
        val labels =
            monthAxisLabels(twelve, Locale.US, slotWidth = 3 * CHAR_WIDTH - 1, widthOf = width, selected = october)
        assertEquals(listOf(null, "Jan", null, "Mar", null, "May", null, "Jul", null, null, "Oct", null), labels)
        val wide = monthAxisLabels(twelve, Locale.US, slotWidth = 9 * CHAR_WIDTH, widthOf = width, selected = october)
        assertEquals(12, wide.filterNotNull().size)
        val newest = monthAxisLabels(twelve, Locale.US, slotWidth = 3 * CHAR_WIDTH - 1, widthOf = width, selected = 11)
        assertEquals("Nov", newest.last())
    }

    @Test
    fun `no months give no labels and a slot of no width keeps only the newest`() {
        assertEquals(emptyList(), monthAxisLabels(emptyList(), Locale.US, slotWidth = 10f, widthOf = width))
        val two = months(YearMonth.of(2026, 1), 2)
        assertEquals(listOf(null, "Feb"), monthAxisLabels(two, Locale.US, slotWidth = 0f, widthOf = width))
    }
}
