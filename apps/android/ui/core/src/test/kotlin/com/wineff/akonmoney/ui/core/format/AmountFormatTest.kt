package com.wineff.akonmoney.ui.core.format

import kotlin.test.Test
import kotlin.test.assertEquals

class AmountFormatTest {
    @Test
    fun `input text drops trailing zeros`() {
        assertEquals("245", minorToInput(24_500, 2))
        assertEquals("12.5", minorToInput(1_250, 2))
        assertEquals("300", minorToInput(300, 0))
    }

    @Test
    fun `fixed input text keeps every fraction digit`() {
        assertEquals("245.00", minorToFixedInput(24_500, 2))
        assertEquals("1.250", minorToFixedInput(1_250, 3))
        assertEquals("300", minorToFixedInput(300, 0))
    }

    @Test
    fun `compact amounts use one decimal above a thousand`() {
        assertEquals("820", formatCompact(820.0))
        assertEquals("1.4k", formatCompact(1_400.0))
        assertEquals("12k", formatCompact(12_000.0))
    }

    @Test
    fun `a minor unit is ten to the exponent`() {
        assertEquals(listOf(1L, 100L, 1_000L), listOf(0, 2, 3).map(::minorUnit))
    }
}
