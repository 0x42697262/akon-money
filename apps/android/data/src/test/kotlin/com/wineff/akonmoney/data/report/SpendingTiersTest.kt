package com.wineff.akonmoney.data.report

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.report.SpendingTier
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SpendingTiersTest {
    @Test
    fun `tiers come from the core in the requested exponent`() = runTest {
        val reports = ReportRepositoryImpl(fakeRunner(FakeStore(), StandardTestDispatcher(testScheduler)))

        assertEquals(
            listOf(SpendingTier("Micro", null, 2_000), SpendingTier("Massive", 2_001, null)),
            reports.spendingTiers(2).first(),
        )
        assertEquals(SpendingTier("Massive", 21, null), reports.spendingTiers(0).first().last())
    }
}
