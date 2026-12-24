package com.wineff.akonmoney.ui.feature.insights.impulse

import kotlin.test.Test
import kotlin.test.assertEquals

private const val PERCENT = 100.0
private const val RATE_TOLERANCE = 1e-9

class ImpulseSamplesTest {
    private val sample = SAMPLE_IMPULSE

    @Test
    fun `the sample's counts agree across the months, weekdays and heatmap`() {
        val weekdays = sample.weekdays.sumOf { it.count }
        assertEquals(sample.periodCount, weekdays)
        assertEquals(sample.periodCount, sample.months.sumOf { it.smallCount })
        assertEquals(weekdays, sample.heat.sumOf { it.count } + sample.untimedCount)
        sample.weekdays.forEach { day ->
            val timed = sample.heat.filter { it.day == day.day }.sumOf { it.count }
            assertEquals(true, timed <= day.count, day.day.name)
        }
    }

    @Test
    fun `the sample's amounts and rates agree`() {
        assertEquals(sample.periodTotalMinor, sample.weekdays.sumOf { it.totalMinor })
        assertEquals(sample.periodTotalMinor, sample.months.sumOf { it.smallTotalMinor })
        sample.months.forEach { month ->
            assertEquals(
                month.smallCount * PERCENT / month.purchaseCount,
                month.ratePct,
                RATE_TOLERANCE,
                month.month.toString(),
            )
        }
        assertEquals(sample.current, sample.months.last())
        assertEquals(sample.current?.smallTotalMinor, sample.topTags.sumOf { it.totalMinor })
        assertEquals(sample.current?.smallCount, sample.topTags.sumOf { it.count })
    }
}
