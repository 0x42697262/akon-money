package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.ui.text.AnnotatedString
import kotlin.test.Test
import kotlin.test.assertEquals

class GroupedDigitsTest {
    private fun shown(text: String): String = GroupedDigits.filter(AnnotatedString(text)).text.text

    @Test
    fun `whole digits group by three, fractions and typed commas stay as they are`() {
        assertEquals("7,000", shown("7000"))
        assertEquals("200,000", shown("200000"))
        assertEquals("1,234,567.891", shown("1234567.891"))
        assertEquals("120+3,500", shown("120+3500"))
        assertEquals("1,25", shown("1,25"))
        assertEquals("999", shown("999"))
        assertEquals("", shown(""))
    }

    @Test
    fun `the cursor maps both ways around the commas`() {
        val mapping = GroupedDigits.filter(AnnotatedString("1234567")).offsetMapping
        assertEquals(0, mapping.originalToTransformed(0))
        assertEquals(2, mapping.originalToTransformed(1))
        assertEquals(3, mapping.originalToTransformed(2))
        assertEquals(9, mapping.originalToTransformed(7))
        assertEquals(1, mapping.transformedToOriginal(2))
        assertEquals(7, mapping.transformedToOriginal(9))
        (0..7).forEach { assertEquals(it, mapping.transformedToOriginal(mapping.originalToTransformed(it))) }
    }
}
