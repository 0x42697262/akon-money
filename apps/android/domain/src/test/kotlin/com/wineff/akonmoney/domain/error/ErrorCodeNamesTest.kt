package com.wineff.akonmoney.domain.error

import kotlin.test.Test
import kotlin.test.assertEquals

private const val LINE = 3L
private const val HTTP_NOT_FOUND = 404

class ErrorCodeNamesTest {
    @Test
    fun `log names are stable snake case without values`() {
        assertEquals("csv_unknown_currency", ErrorCode.CsvUnknownCurrency(LINE, "XXX").logName())
        assertEquals("amount_not_positive", ErrorCode.AmountNotPositive.logName())
        assertEquals("rate_service_refused", ErrorCode.RateServiceRefused(HTTP_NOT_FOUND).logName())
    }
}
