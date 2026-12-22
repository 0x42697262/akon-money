package com.wineff.akonmoney.data.currency

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.RateResolution
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val FRIDAY: LocalDate = LocalDate.parse("2026-11-13")
private const val FETCH_FAILED_EVENT = "rate_fetch_failed"

class RateFetchFailureTest {
    @Test
    fun `a failed rate fetch reaches the debug log without its message`() = runTest {
        val log = RecordingLog()
        val offline = RateSource { _, _, _ -> throw DomainError.Network("https://rates.invalid/secret timeout") }
        val repository =
            CurrencyRepositoryImpl(fakeRunner(FakeStore(), StandardTestDispatcher(testScheduler), log = log), offline)

        assertEquals(RateResolution.NeedsManualRate(null), repository.rateFor("USD", FRIDAY))

        val event = log.named(FETCH_FAILED_EVENT).single()
        assertEquals(mapOf<String, Any?>("from" to "USD", "to" to "PHP", "cause" to "none"), event.fields)
        assertTrue(log.events.none { logged -> logged.fields.values.any { it.toString().contains("secret") } })
    }
}
