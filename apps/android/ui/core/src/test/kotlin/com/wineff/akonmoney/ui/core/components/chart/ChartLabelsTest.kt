package com.wineff.akonmoney.ui.core.components.chart

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PHONE_320_CHART_DP = 256f
private const val WIDE_CHART_DP = 600f

class ChartLabelsTest {
    private fun assertNoOverlap(visible: Set<Int>, count: Int, widthDp: Float, labelDp: Float) {
        val slot = widthDp / count
        visible.sorted().zipWithNext().forEach { (left, right) ->
            assertTrue((right - left) * slot >= labelDp, "labels $left and $right overlap in $visible")
        }
    }

    @Test
    fun `months are three letters in every English locale and never a single letter`() {
        listOf(Locale.US, Locale.UK, Locale.ENGLISH).forEach { locale ->
            Month.entries.forEach { month ->
                val text = monthAxisLabel(YearMonth.of(2026, month), locale)
                assertEquals(ChartConstants.MONTH_LABEL_LENGTH, text.length, "$month in $locale is $text")
            }
        }
        assertEquals("May", monthAxisLabel(YearMonth.of(2026, Month.MAY), Locale.US))
        assertEquals("Sep", monthAxisLabel(YearMonth.of(2026, Month.SEPTEMBER), Locale.UK))
    }

    @Test
    fun `weekdays run Mon to Sun and days are day numbers`() {
        assertEquals(
            listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun"),
            DayOfWeek.entries.map { weekdayAxisLabel(it, Locale.US) },
        )
        assertEquals("29", dayAxisLabel(LocalDate.parse("2026-10-29")))
    }

    @Test
    fun `twelve months fit at 320 dp by labelling every other bar from the latest`() {
        val visible = ChartLabels.visible(12, null, ChartLabelStyle.Months, PHONE_320_CHART_DP)
        assertEquals(setOf(1, 3, 5, 7, 9, 11), visible)
        assertNoOverlap(visible, 12, PHONE_320_CHART_DP, ChartConstants.MONTH_LABEL_DP)
    }

    @Test
    fun `the selected month is always labelled and its crowded neighbours step aside`() {
        val visible = ChartLabels.visible(12, 10, ChartLabelStyle.Months, PHONE_320_CHART_DP)
        assertTrue(10 in visible)
        assertEquals(setOf(1, 3, 5, 7, 10), visible)
        assertNoOverlap(visible, 12, PHONE_320_CHART_DP, ChartConstants.MONTH_LABEL_DP)
    }

    @Test
    fun `months that fit are all labelled`() {
        assertEquals((0 until 12).toSet(), ChartLabels.visible(12, null, ChartLabelStyle.Months, WIDE_CHART_DP))
        assertEquals((0 until 4).toSet(), ChartLabels.visible(4, 2, ChartLabelStyle.Months, PHONE_320_CHART_DP))
    }

    @Test
    fun `days show 1 8 15 22 29 plus the selected day`() {
        assertEquals(setOf(0, 7, 14, 21, 28), ChartLabels.visible(31, null, ChartLabelStyle.Days, PHONE_320_CHART_DP))
        val withSelection = ChartLabels.visible(31, 8, ChartLabelStyle.Days, PHONE_320_CHART_DP)
        assertEquals(setOf(0, 8, 14, 21, 28), withSelection)
        assertNoOverlap(withSelection, 31, PHONE_320_CHART_DP, ChartConstants.DAY_LABEL_DP)
    }

    @Test
    fun `weekdays are all labelled`() {
        assertEquals((0 until 7).toSet(), ChartLabels.visible(7, 3, ChartLabelStyle.Weekdays, PHONE_320_CHART_DP))
    }

    @Test
    fun `no bars means no labels`() {
        assertEquals(emptySet(), ChartLabels.visible(0, null, ChartLabelStyle.Months, PHONE_320_CHART_DP))
    }
}
