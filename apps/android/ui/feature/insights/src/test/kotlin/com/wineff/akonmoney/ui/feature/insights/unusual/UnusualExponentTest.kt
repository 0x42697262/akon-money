package com.wineff.akonmoney.ui.feature.insights.unusual

import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import kotlin.test.Test
import kotlin.test.assertEquals

private val YEN = CurrencyFormat("¥", 0)
private val DINAR = CurrencyFormat("KWD ", 3)

class UnusualExponentTest {
    @Test
    fun `flagged expenses follow a zero-decimal main currency`() {
        val rows = unusualRows(SAMPLE_UNUSUAL, UNUSUAL_TAGS, YEN)

        assertEquals("¥252,000" to "¥60,000", rows[0].amount to rows[0].median)
        assertEquals("¥1,234,567,890", rows[3].amount)
    }

    @Test
    fun `flagged expenses keep a three-decimal amount and round the median to whole units`() {
        val rows = unusualRows(SAMPLE_UNUSUAL, UNUSUAL_TAGS, DINAR)

        assertEquals("KWD 252" to "KWD 60", rows[0].amount to rows[0].median)
        assertEquals("KWD 1,234,567.890", rows[3].amount)
        assertEquals("KWD 30.100", rows[6].amount)
        assertEquals("KWD 12", rows[6].median)
    }

    @Test
    fun `spikes follow the main currency exponent`() {
        val yen = unusualSpikes(YEN)
        assertEquals(listOf("¥252,000", "¥153,000", "¥179,900", "¥53,000"), yen.map { it.amount })
        assertEquals(listOf("¥62,000", "¥30,000", "¥179,900", "¥16,000"), yen.map { it.baseline })

        val dinar = unusualSpikes(DINAR)
        assertEquals(listOf("KWD 252", "KWD 153", "KWD 179.900", "KWD 53"), dinar.map { it.amount })
        assertEquals(listOf("KWD 62", "KWD 30", "KWD 180", "KWD 16"), dinar.map { it.baseline })
    }

    private fun unusualSpikes(format: CurrencyFormat) = spikeRows(SAMPLE_UNUSUAL, UNUSUAL_TAGS, format)

    @Test
    fun `rate texts keep one decimal and drop a trailing zero`() {
        val chart = checkNotNull(rateChart(SAMPLE_UNUSUAL))

        assertEquals(listOf("2%", "3.5%", "4.1%", "2.8%", "6.3%", "7.5%"), chart.rateTexts)
        assertEquals("5%", chart.baselineText)
        assertEquals("7.5%", chart.latest)
    }
}
