package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.model.ScanBatchDuplicate
import com.wineff.akonmoney.domain.model.ScanDuplicateMatch
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.ffi.BatchDuplicateOut
import com.wineff.akonmoney.ffi.DuplicateMatchOut
import com.wineff.akonmoney.ffi.DuplicateQueryInput
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class ScanBatchDuplicatesTest {
    private val asked = mutableListOf<Pair<List<DuplicateQueryInput>, List<UInt>>>()
    private val store =
        object : FakeStore() {
            override fun findDuplicatesInBatch(
                rows: List<DuplicateQueryInput>,
                photos: List<UInt>,
                zoneId: String,
            ): List<BatchDuplicateOut> {
                asked += rows to photos
                return listOf(BatchDuplicateOut(1u, DuplicateMatchOut.LIKELY, 0u))
            }
        }

    @Test
    fun `the core checks a batch's rows against its earlier photos' rows`() = runTest {
        val scans = ScanRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val query = ScanDuplicateQuery(39_000, "PHP", LocalDate.of(2026, 12, 28), "CHKN ADOBO", "Kusina Verde")
        val found = scans.batchDuplicates(listOf(query, query), listOf(0, 1))
        assertEquals(listOf(ScanBatchDuplicate(1, ScanDuplicateMatch.Likely, 0)), found)
        assertEquals(listOf(0u, 1u), asked.single().second)
        assertEquals("2026-12-28", asked.single().first.first().spentAt)
    }
}
