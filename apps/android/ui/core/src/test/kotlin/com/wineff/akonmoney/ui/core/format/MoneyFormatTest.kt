package com.wineff.akonmoney.ui.core.format

import kotlin.test.Test
import kotlin.test.assertEquals

class MoneyFormatTest {
    private val peso = CurrencyFormat(symbol = "₱", exponent = 2)
    private val yen = CurrencyFormat(symbol = "¥", exponent = 0)
    private val dinar = CurrencyFormat(symbol = "KD", exponent = 3)

    @Test
    fun `whole amounts drop the fraction`() {
        assertEquals("₱18,420", formatMoney(1_842_000, peso))
    }

    @Test
    fun `fractional amounts keep every minor digit`() {
        assertEquals("₱1,128.75", formatMoney(112_875, peso))
        assertEquals("₱0.50", formatMoney(50, peso))
        assertEquals("₱0.05", formatMoney(5, peso))
    }

    @Test
    fun `small amounts have no separator`() {
        assertEquals("₱189", formatMoney(18_900, peso))
        assertEquals("₱0", formatMoney(0, peso))
    }

    @Test
    fun `zero exponent currencies have no fraction`() {
        assertEquals("¥1,500", formatMoney(1_500, yen))
    }

    @Test
    fun `three digit exponent`() {
        assertEquals("KD1,234.567", formatMoney(1_234_567, dinar))
    }

    @Test
    fun `large amounts group every three digits`() {
        assertEquals("₱1,234,567,890", formatMoney(123_456_789_000, peso))
    }

    @Test
    fun `negative amounts use a true minus sign`() {
        assertEquals("\u2212₱245", formatMoney(-24_500, peso))
        assertEquals("\u2212₱1,223.75", formatMoney(-122_375, peso))
    }

    @Test
    fun `always mode keeps a zero fraction`() {
        assertEquals("₱245.00", formatMoney(24_500, peso, FractionMode.Always))
        assertEquals("¥1,500", formatMoney(1_500, yen, FractionMode.Always))
    }

    @Test
    fun `never mode rounds half away from zero to whole units`() {
        assertEquals("₱1,129", formatMoney(112_875, peso, FractionMode.Never))
        assertEquals("₱2", formatMoney(150, peso, FractionMode.Never))
        assertEquals("₱1", formatMoney(149, peso, FractionMode.Never))
        assertEquals("\u2212₱2", formatMoney(-150, peso, FractionMode.Never))
    }

    @Test
    fun `long min value does not overflow`() {
        assertEquals("\u2212₱92,233,720,368,547,758.08", formatMoney(Long.MIN_VALUE, peso))
    }
}
