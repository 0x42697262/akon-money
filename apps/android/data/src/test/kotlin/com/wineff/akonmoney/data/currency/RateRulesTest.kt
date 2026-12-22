package com.wineff.akonmoney.data.currency

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.clockAt
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.rates.FetchedRate
import com.wineff.akonmoney.data.rates.FrankfurterParser
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.ffi.CurrencyRateInput
import com.wineff.akonmoney.ffi.RateInputRecord
import com.wineff.akonmoney.ffi.RateNeedOut
import com.wineff.akonmoney.ffi.StoredRateOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue

private val TODAY: LocalDate = LocalDate.parse("2026-11-15")
private val FRIDAY: LocalDate = LocalDate.parse("2026-11-13")
private val SATURDAY: LocalDate = LocalDate.parse("2026-11-14")

private class FakeRateSource(private val answer: (base: String, symbol: String, date: LocalDate) -> FetchedRate) :
    RateSource {
    val requests = mutableListOf<Triple<String, String, LocalDate>>()

    override suspend fun fetch(base: String, symbol: String, date: LocalDate): FetchedRate {
        requests += Triple(base, symbol, date)
        return answer(base, symbol, date)
    }
}

class RateRulesTest {
    private val store = FakeStore()

    private fun TestScope.repository(source: RateSource): CurrencyRepositoryImpl = CurrencyRepositoryImpl(
        fakeRunner(store, StandardTestDispatcher(testScheduler), clockAt("2026-11-15T04:00:00Z")),
        source,
    )

    @Test
    fun `a rate published for the requested date is official`() = runTest {
        val source = FakeRateSource { _, _, _ -> FetchedRate("63.813", FRIDAY) }

        val resolution = repository(source).rateFor("USD", FRIDAY)

        assertEquals(RateResolution.Resolved(ExchangeRate("63.813", RateOrigin.Ecb, FRIDAY)), resolution)
        assertEquals(listOf(Triple("USD", "PHP", FRIDAY)), source.requests)
        assertEquals("ecb", store.storedRate("USD", "PHP", "2026-11-13")?.source)
    }

    @Test
    fun `an older rate for today is provisional`() = runTest {
        val source = FakeRateSource { _, _, _ -> FetchedRate("63.813", FRIDAY) }

        val resolution = repository(source).rateFor("USD", TODAY)

        assertEquals(RateResolution.Resolved(ExchangeRate("63.813", RateOrigin.EcbProvisional, TODAY)), resolution)
        assertEquals("ecb_provisional", store.storedRate("USD", "PHP", "2026-11-15")?.source)
    }

    @Test
    fun `an older rate for a past weekend day is official for the requested date`() = runTest {
        val source = FakeRateSource { _, _, _ -> FetchedRate("63.813", FRIDAY) }

        val resolution = repository(source).rateFor("USD", SATURDAY)

        assertEquals(RateResolution.Resolved(ExchangeRate("63.813", RateOrigin.Ecb, SATURDAY)), resolution)
    }

    @Test
    fun `a cached official rate is used without a request`() = runTest {
        store.rates[Triple("USD", "PHP", "2026-11-13")] = StoredRateOut("USD", "PHP", "2026-11-13", "60", "ecb")
        val source = FakeRateSource { _, _, _ -> error("no request expected") }

        val resolution = repository(source).rateFor("USD", FRIDAY)

        assertEquals(RateResolution.Resolved(ExchangeRate("60", RateOrigin.Ecb, FRIDAY)), resolution)
        assertTrue(source.requests.isEmpty())
    }

    @Test
    fun `offline asks for a manual rate with the last known one`() = runTest {
        store.rates[Triple("USD", "PHP", "2026-11-01")] = StoredRateOut("USD", "PHP", "2026-11-01", "58", "manual")
        val source = FakeRateSource { _, _, _ -> throw DomainError.Network("offline") }

        val resolution = repository(source).rateFor("USD", FRIDAY)

        val lastKnown = ExchangeRate("58", RateOrigin.Manual, LocalDate.parse("2026-11-01"))
        assertEquals(RateResolution.NeedsManualRate(lastKnown), resolution)
    }

    @Test
    fun `a currency without online rates never fetches`() = runTest {
        val source = FakeRateSource { _, _, _ -> error("no request expected") }

        val resolution = repository(source).rateFor("VND", FRIDAY)

        assertEquals(RateResolution.NeedsManualRate(null), resolution)
        assertTrue(source.requests.isEmpty())
    }

    @Test
    fun `the online toggle off never fetches`() = runTest {
        store.appState[PreferenceKeys.ONLINE_RATES] = "0"
        val source = FakeRateSource { _, _, _ -> error("no request expected") }

        val resolution = repository(source).rateFor("USD", FRIDAY)

        assertEquals(RateResolution.NeedsManualRate(null), resolution)
    }

    @Test
    fun `the main currency needs no rate`() = runTest {
        val resolution = repository(FakeRateSource { _, _, _ -> error("no request") }).rateFor("PHP", FRIDAY)

        assertEquals(RateResolution.Same, resolution)
    }

    @Test
    fun `a manual rate is remembered for its date`() = runTest {
        val rate = repository(FakeRateSource { _, _, _ -> error("no request") }).setManualRate("USD", FRIDAY, "61")

        assertEquals(ExchangeRate("61", RateOrigin.Manual, FRIDAY), rate)
        assertEquals("manual", store.storedRate("USD", "PHP", "2026-11-13")?.source)
    }

    @Test
    fun `refreshing provisional rates applies only official ones`() = runTest {
        val applied = mutableListOf<Pair<String, RateInputRecord>>()
        val refreshing =
            object : FakeStore() {
                override fun provisionalRateNeeds() =
                    listOf(RateNeedOut("USD", "2026-11-13"), RateNeedOut("JPY", "2026-11-15"))

                override fun applyRate(fromCode: String, rate: RateInputRecord): Long {
                    applied += fromCode to rate
                    return 2
                }
            }
        val source = FakeRateSource { _, _, _ -> FetchedRate("63.9", FRIDAY) }
        val repository =
            CurrencyRepositoryImpl(
                fakeRunner(refreshing, StandardTestDispatcher(testScheduler), clockAt("2026-11-15T04:00:00Z")),
                source,
            )

        val updated = repository.refreshProvisional()

        assertEquals(2, updated)
        assertEquals(listOf("USD"), applied.map { it.first })
        assertEquals("2026-11-13", applied.single().second.date)
    }

    @Test
    fun `changing the main currency reports missing rates before touching data`() = runTest {
        val rebasing =
            object : FakeStore() {
                var rebased: List<CurrencyRateInput>? = null

                override fun rebaseRateNeeds(newMainCode: String, zoneMinutes: Int) =
                    listOf(RateNeedOut("PHP", "2026-11-13"), RateNeedOut("VND", "2026-11-13"))

                override fun rebaseMainCurrency(
                    newMainCode: String,
                    rates: List<CurrencyRateInput>,
                    zoneMinutes: Int,
                ): Long {
                    rebased = rates
                    return rates.size.toLong()
                }
            }
        val source = FakeRateSource { _, _, _ -> FetchedRate("0.0157", FRIDAY) }
        val repository =
            CurrencyRepositoryImpl(
                fakeRunner(rebasing, StandardTestDispatcher(testScheduler), clockAt("2026-11-15T04:00:00Z")),
                source,
            )

        val first = repository.changeMainCurrency("USD").toList()
        assertEquals(MainCurrencyChange.NeedsManualRates(listOf(RateNeed("VND", FRIDAY))), first.last())
        assertEquals(null, rebasing.rebased)

        val second = repository.changeMainCurrency("USD", mapOf(RateNeed("VND", FRIDAY) to "0.00004")).toList()
        val done = assertIs<MainCurrencyChange.Done>(second.last())
        assertEquals(2, done.updated)
        assertEquals("USD", done.currency.code)
        assertEquals(listOf("0.0157", "0.00004"), rebasing.rebased?.map { it.rate.rate })
        assertTrue(second.first() is MainCurrencyChange.Resolving)
    }

    @Test
    fun `the Frankfurter body keeps the published rate text and date`() {
        val body = """{"amount":1.0,"base":"USD","date":"2026-11-13","rates":{"PHP":63.813}}"""

        assertEquals(FetchedRate("63.813", FRIDAY), FrankfurterParser.parse(body, "USD", "PHP"))
    }

    @Test
    fun `a Frankfurter body without the symbol is a network error`() {
        val body = """{"amount":1.0,"base":"USD","date":"2026-11-13","rates":{}}"""

        assertFailsWith<DomainError.Network> { FrankfurterParser.parse(body, "USD", "PHP") }
    }

    @Test
    fun `saved rates list the newest rate of each pair`() = runTest {
        store.rates[Triple("USD", "PHP", "2026-11-12")] = StoredRateOut("USD", "PHP", "2026-11-12", "58", "ecb")
        store.rates[Triple("USD", "PHP", "2026-11-13")] = StoredRateOut("USD", "PHP", "2026-11-13", "63.813", "ecb")
        store.rates[Triple("VND", "PHP", "2026-11-14")] = StoredRateOut("VND", "PHP", "2026-11-14", "0.0023", "manual")

        val saved = repository(FakeRateSource { _, _, _ -> error("no request expected") }).savedRates().first()

        assertEquals(
            listOf(
                SavedRate("USD", "PHP", ExchangeRate("63.813", RateOrigin.Ecb, FRIDAY)),
                SavedRate("VND", "PHP", ExchangeRate("0.0023", RateOrigin.Manual, SATURDAY)),
            ),
            saved,
        )
    }
}
