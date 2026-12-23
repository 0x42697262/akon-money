package com.wineff.akonmoney.data.currency

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.RecordingLog
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.rates.FetchedRate
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.ffi.RateInputRecord
import com.wineff.akonmoney.ffi.RateNeedOut
import kotlinx.coroutines.flow.toList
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
        assertEquals(
            mapOf<String, Any?>(
                "from" to "USD",
                "to" to "PHP",
                "cause" to "none",
                "code" to "rate_service_unreachable",
            ),
            event.fields,
        )
        assertTrue(log.events.none { logged -> logged.fields.values.any { it.toString().contains("secret") } })
    }

    @Test
    fun `a batch stops asking the network after its first failure`() = runTest {
        var requests = 0
        val offline =
            RateSource { _, _, _ ->
                requests += 1
                throw DomainError.Network("offline", transient = true)
            }
        val refreshing =
            object : FakeStore() {
                override fun provisionalRateNeeds() = listOf(
                    RateNeedOut("USD", "2026-11-13"),
                    RateNeedOut("JPY", "2026-11-13"),
                    RateNeedOut("USD", "2026-11-14"),
                )
            }
        val refresher =
            CurrencyRepositoryImpl(fakeRunner(refreshing, StandardTestDispatcher(testScheduler)), offline)

        assertEquals(0, refresher.refreshProvisional())
        assertEquals(1, requests)

        requests = 0
        val rebasing =
            object : FakeStore() {
                override fun rebaseRateNeeds(newMainCode: String, zoneId: String) =
                    listOf(RateNeedOut("PHP", "2026-11-13"), RateNeedOut("JPY", "2026-11-13"))
            }
        val rebaser = CurrencyRepositoryImpl(fakeRunner(rebasing, StandardTestDispatcher(testScheduler)), offline)

        assertEquals(
            MainCurrencyChange.NeedsManualRates(listOf(RateNeed("PHP", FRIDAY), RateNeed("JPY", FRIDAY))),
            rebaser.changeMainCurrency("USD").toList().last(),
        )
        assertEquals(1, requests)
    }

    @Test
    fun `an answer that has no rate for one pair does not stop the batch`() = runTest {
        val asked = mutableListOf<String>()
        val source =
            RateSource { base, _, date ->
                asked += "$base@$date"
                if (base == "USD") throw DomainError.Network("rate service answered HTTP 404")
                FetchedRate("0.0094", FRIDAY)
            }
        val applied = mutableListOf<String>()
        val refreshing =
            object : FakeStore() {
                override fun provisionalRateNeeds() =
                    listOf(RateNeedOut("USD", "1990-01-01"), RateNeedOut("JPY", "2026-11-13"))

                override fun applyRate(fromCode: String, rate: RateInputRecord): Long {
                    applied += fromCode
                    return 1
                }
            }
        val repository = CurrencyRepositoryImpl(fakeRunner(refreshing, StandardTestDispatcher(testScheduler)), source)

        assertEquals(1, repository.refreshProvisional())
        assertEquals(listOf("USD@1990-01-01", "JPY@2026-11-13"), asked)
        assertEquals(listOf("JPY"), applied)
    }
}
