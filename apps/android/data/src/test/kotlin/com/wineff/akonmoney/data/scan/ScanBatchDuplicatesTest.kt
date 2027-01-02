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
    private val asked = mutableListOf<Triple<List<DuplicateQueryInput>, List<UInt>, List<Boolean>>>()
    private val store =
        object : FakeStore() {
            override fun findDuplicatesInBatch(
                rows: List<DuplicateQueryInput>,
                photos: List<UInt>,
                candidates: List<Boolean>,
                zoneId: String,
            ): List<BatchDuplicateOut> {
                asked += Triple(rows, photos, candidates)
                return listOf(BatchDuplicateOut(1u, DuplicateMatchOut.LIKELY, 0u))
            }
        }

    @Test
    fun `the core checks a batch's rows against its earlier photos' rows`() = runTest {
        val scans = ScanRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val query = ScanDuplicateQuery(39_000, "PHP", LocalDate.of(2026, 12, 28), "CHKN ADOBO", "Kusina Verde")
        val found = scans.batchDuplicates(listOf(query, query), listOf(0, 1), listOf(false, true))
        assertEquals(listOf(ScanBatchDuplicate(1, ScanDuplicateMatch.Likely, 0)), found)
        assertEquals(listOf(0u, 1u), asked.single().second)
        assertEquals(listOf(false, true), asked.single().third, "only rows that will be saved are candidates")
        assertEquals("2026-12-28", asked.single().first.first().spentAt)
    }
}
