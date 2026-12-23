package com.wineff.akonmoney.data.preview

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.unusual.SPIKE
import com.wineff.akonmoney.data.unusual.extendedOut
import com.wineff.akonmoney.data.unusual.rolling
import com.wineff.akonmoney.data.unusual.zAnomaly
import com.wineff.akonmoney.data.unusual.zScore
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.ffi.AnomalyBadgeOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.ProjectionMethodInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

private data class PreviewCall(val from: String, val to: String, val options: ExtendedOptionsInput, val zone: String)

private class PreviewStore(val report: ExtendedReportOut) : FakeStore() {
    val calls = mutableListOf<PreviewCall>()

    override fun extendedMetrics(
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zoneId: String,
    ): ExtendedReportOut {
        calls += PreviewCall(from, to, options, zoneId)
        return report
    }
}

class ReportPreviewRepositoryTest {
    @Test
    fun `one full-history report with the saved method feeds both previews and looks up no notes`() = runTest {
        val anomalies = listOf(zAnomaly(7, "2026-11-12", AnomalyBadgeOut.EXTREME))
        val store = PreviewStore(extendedOut(zScore(anomalies), rolling(listOf(SPIKE))))
        store.appState[PreferenceKeys.PROJECTION_METHOD] = "linear"
        val repository = ReportPreviewRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val previews = repository.previews().first()

        assertEquals(
            listOf(
                PreviewCall(
                    "",
                    "",
                    ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.LINEAR),
                    "Asia/Manila",
                ),
            ),
            store.calls,
        )
        assertEquals(ProjectionMethod.Linear, previews.projection.method)
        assertEquals(42, previews.projection.transactionCount)
        assertEquals(42, previews.unusual.transactionCount)
        assertEquals(listOf(LocalDate.parse("2026-11-12")), previews.unusual.expenses.map { it.date })
        assertEquals(listOf(""), previews.unusual.expenses.map { it.note })
    }
}
