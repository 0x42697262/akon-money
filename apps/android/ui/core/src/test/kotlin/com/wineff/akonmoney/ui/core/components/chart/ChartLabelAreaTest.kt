package com.wineff.akonmoney.ui.core.components.chart

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DOUBLE_TEXT = 2f
private const val SMALL_TEXT = 0.85f

class ChartLabelAreaTest {
    @Test
    fun `the label band doubles at 200 percent text`() {
        assertEquals(36.dp, labelArea(18.dp, DOUBLE_TEXT))
    }

    @Test
    fun `the label band never shrinks below its default`() {
        assertEquals(18.dp, labelArea(18.dp, 1f))
        assertEquals(18.dp, labelArea(18.dp, SMALL_TEXT))
    }
}
