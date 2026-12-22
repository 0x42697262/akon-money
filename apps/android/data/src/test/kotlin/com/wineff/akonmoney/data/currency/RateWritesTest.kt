package com.wineff.akonmoney.data.currency

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.rates.FetchedRate
import com.wineff.akonmoney.data.rates.RateSource
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.SavedRate
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private val FRIDAY: LocalDate = LocalDate.parse("2026-11-13")

class RateWritesTest {
    @Test
    fun `remembered rates are writes that open saved-rate lists see`() = runTest {
        val source = RateSource { _, _, _ -> FetchedRate("63.813", FRIDAY) }
        val repository = CurrencyRepositoryImpl(fakeRunner(FakeStore(), StandardTestDispatcher(testScheduler)), source)
        val seen = mutableListOf<List<SavedRate>>()
        repository.savedRates().onEach { seen += it }.launchIn(backgroundScope)
        runCurrent()

        repository.setManualRate("VND", FRIDAY, "0.0023")
        runCurrent()
        repository.rateFor("USD", FRIDAY)
        runCurrent()

        val manual = SavedRate("VND", "PHP", ExchangeRate("0.0023", RateOrigin.Manual, FRIDAY))
        val fetched = SavedRate("USD", "PHP", ExchangeRate("63.813", RateOrigin.Ecb, FRIDAY))
        assertEquals(listOf(listOf(), listOf(manual), listOf(fetched, manual)), seen)
    }
}
