package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val YEN = CurrencyFormat("¥", 0)
private val DINAR = CurrencyFormat("KWD ", 3)
private val NOV_1 = LocalDate.parse("2026-11-01")
private val TODAY = LocalDate.parse("2026-11-14")

class MainCurrencyExponentTest {
    private val window = Window(NOV_1, TODAY)

    private fun stats(currency: CurrencyFormat): List<String> {
        val report = sampleReport()
        val overview =
            overviewUi(sampleOverview(NOV_1, TODAY), report, report, GroupBy.Category, window, TODAY, currency)
        return overview.stats.map { it.value }
    }

    @Test
    fun `stat tiles follow a zero-decimal main currency`() {
        assertEquals(listOf("¥1,842,000", "41", "¥131,571", "¥18,900"), stats(YEN))
    }

    @Test
    fun `stat tiles follow a three-decimal main currency`() {
        assertEquals(listOf("KWD 1,842", "41", "KWD 132", "KWD 19"), stats(DINAR))
    }

    @Test
    fun `top rows follow the main currency exponent`() {
        val yen = daysUi(sampleReport(), window, YEN)
        assertEquals(listOf("¥411,200", "¥220,000"), yen.topDays.map { it.amount })
        assertEquals(listOf("¥320,000"), yen.topTransactions.map { it.amount })
        val dinar = daysUi(sampleReport(), window, DINAR)
        assertEquals(listOf("KWD 411", "KWD 220"), dinar.topDays.map { it.amount })
        assertEquals(listOf("KWD 320"), dinar.topTransactions.map { it.amount })
    }
}
