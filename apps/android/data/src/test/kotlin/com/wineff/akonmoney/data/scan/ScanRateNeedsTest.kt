package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.OcrPage
import com.wineff.akonmoney.ffi.OcrPageInput
import com.wineff.akonmoney.ffi.RateNeedOut
import com.wineff.akonmoney.ffi.ReceiptParseOut
import com.wineff.akonmoney.ffi.ReceiptVatOut
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals

private val NEED = RateNeedOut("USD", "2026-12-27")

private fun read(needs: List<RateNeedOut>, store: String) = ReceiptParseOut(
    rows = emptyList(),
    currencyCode = "PHP",
    date = null,
    time = null,
    storeName = store,
    totalMinor = null,
    totalSource = null,
    totalPrinted = false,
    rowsSumMinor = null,
    rowsMatchTotal = false,
    cashMinusChangeMinor = null,
    subtotalMinor = null,
    serviceMinor = null,
    taxMinor = null,
    vatMinor = null,
    vat = ReceiptVatOut.NOT_PRINTED,
    discounts = emptyList(),
    lines = emptyList(),
    slip = false,
    confirmation = null,
    payee = null,
    problems = emptyList(),
    rateNeeds = needs,
)

private class ReadingStore(private val needs: List<RateNeedOut>) : FakeStore() {
    var reads = 0

    override fun readReceipt(page: OcrPageInput, zoneId: String): ReceiptParseOut {
        reads += 1
        return if (reads == 1) read(needs, "first") else read(emptyList(), "second")
    }
}

class ScanRateNeedsTest {
    @Test
    fun `a page whose pairs need rates is read again once the rates are fetched`() = runTest {
        val store = ReadingStore(listOf(NEED))
        val asked = mutableListOf<Pair<String, LocalDate>>()
        val scans =
            ScanRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler))) { code, date ->
                asked += code to date
                true
            }
        val parsed = scans.parse(OcrPage(1, 1, emptyList()), "PHP")
        assertEquals(listOf("USD" to LocalDate.of(2026, 12, 27)), asked)
        assertEquals(2, store.reads)
        assertEquals("second", parsed.storeName)
    }

    @Test
    fun `a page without pairs is read once`() = runTest {
        val store = ReadingStore(emptyList())
        val scans = ScanRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler))) { _, _ -> true }
        assertEquals("first", scans.parse(OcrPage(1, 1, emptyList()), "PHP").storeName)
        assertEquals(1, store.reads)
    }

    @Test
    fun `a page is not read again when no needed rate could be fetched`() = runTest {
        val store = ReadingStore(listOf(NEED))
        val scans = ScanRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler))) { _, _ -> false }
        assertEquals("first", scans.parse(OcrPage(1, 1, emptyList()), "PHP").storeName)
        assertEquals(1, store.reads)
    }
}
