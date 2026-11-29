package com.wineff.akonmoney.data.projection

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.report.CategoryProjection
import com.wineff.akonmoney.domain.report.MonthTotal
import com.wineff.akonmoney.domain.report.PacePoint
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ProjectionPoint
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.RemainingMonth
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TrafficLight
import com.wineff.akonmoney.domain.report.YearEndCategory
import com.wineff.akonmoney.domain.report.YearEndReport
import com.wineff.akonmoney.ffi.CategoryProjectionOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.ImpulseReportOut
import com.wineff.akonmoney.ffi.MomentumLabelOut
import com.wineff.akonmoney.ffi.MomentumReportOut
import com.wineff.akonmoney.ffi.MonthlyTotalOut
import com.wineff.akonmoney.ffi.PacePointOut
import com.wineff.akonmoney.ffi.ProjectionMethodInput
import com.wineff.akonmoney.ffi.ProjectionPointOut
import com.wineff.akonmoney.ffi.ProjectionReportOut
import com.wineff.akonmoney.ffi.RemainingMonthOut
import com.wineff.akonmoney.ffi.RollingReportOut
import com.wineff.akonmoney.ffi.ScenarioReportOut
import com.wineff.akonmoney.ffi.TrafficLightOut
import com.wineff.akonmoney.ffi.TrendOut
import com.wineff.akonmoney.ffi.YearEndCategoryOut
import com.wineff.akonmoney.ffi.YearEndReportOut
import com.wineff.akonmoney.ffi.ZScoreReportOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val OLD_STORE =
    """[{"targetMonth":"2026-10","method":"weighted","central":45678.91234567891,"low":40123.5,""" +
        """"high":51234.32469135782,"savedAt":"2026-09-30"},{"targetMonth":"2026-11","method":"linear",""" +
        """"central":38000,"low":31000.25,"high":12345678.9,"savedAt":"2026-10-31"}]"""

private val OCT_ENTRY =
    StoredProjection("2026-10", ProjectionMethod.Weighted, 45678.91234567891, 40123.5, 51234.32469135782, "2026-09-30")
private val NOV_ENTRY =
    StoredProjection("2026-11", ProjectionMethod.Linear, 38000.0, 31000.25, 12345678.9, "2026-10-31")

private class ProjectionStore(val report: ExtendedReportOut) : FakeStore() {
    val calls = mutableListOf<Triple<Pair<String, String>, ExtendedOptionsInput, Int>>()

    override fun extendedMetrics(
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zoneMinutes: Int,
    ): ExtendedReportOut {
        calls += Triple(from to to, options, zoneMinutes)
        return report
    }
}

private fun projectionOut() = ProjectionReportOut(
    method = ProjectionMethodInput.LINEAR,
    actual = listOf(MonthlyTotalOut("2026-09", 30000.0), MonthlyTotalOut("2026-10", 32000.5)),
    forecast = listOf(ProjectionPointOut("2026-11", 33000.0, 30000.0, 36000.0)),
    nextMonth = ProjectionPointOut("2026-11", 33000.0, 30000.0, 36000.0),
    threeMonthAverage = 31000.25,
    directionPct = 6.45,
    byCategory = listOf(CategoryProjectionOut("Food", "#FF9500", listOf(1000.0, 1200.0), 1300.0, 1200.0, true)),
)

private fun yearEndOut() = YearEndReportOut(
    year = 2026,
    asOfDate = "2026-11-14",
    asOfDay = 318u,
    daysInYear = 365u,
    ytd = 318000.0,
    projectedAnnual = 365000.0,
    spentPctOfProjection = 87.1,
    priorYearAnnual = 300000.0,
    traffic = TrafficLightOut.RED,
    dailyRunRate = 1000.0,
    monthlyRunRate = 30416.67,
    pace = listOf(PacePointOut(1u, 1000.0, 900.0, null), PacePointOut(365u, null, 300000.0, 365000.0)),
    categories = listOf(YearEndCategoryOut("Food", "#FF9500", 120000.0, 100000.0, 20.0, true)),
    remainingMonths = listOf(RemainingMonthOut("2026-11", 14000.0, null), RemainingMonthOut("2026-12", null, 31000.0)),
)

private fun extendedOut(yearEnd: YearEndReportOut? = yearEndOut(), count: Long = 42) = ExtendedReportOut(
    transactionCount = count,
    zScore = ZScoreReportOut(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0.0),
    rolling = RollingReportOut(emptyList(), emptyList(), emptyList(), emptyList(), null, null),
    impulse =
    ImpulseReportOut(
        0.0,
        0.0,
        emptyList(),
        emptyList(),
        "",
        0.0,
        0.0,
        0,
        0.0,
        TrendOut.FLAT,
        0.0,
        emptyList(),
        emptyList(),
        emptyList(),
        emptyList(),
    ),
    momentum = MomentumReportOut(MomentumLabelOut.NEUTRAL, 0.0, 0.0, 0.0, 0.0, emptyList(), emptyList(), emptyList()),
    projection = projectionOut(),
    yearEnd = yearEnd,
    scenarios = ScenarioReportOut(emptyList(), 0.0, 0.0, emptyList()),
    insights = emptyList(),
)

class ProjectionRepositoryTest {
    @Test
    fun `the keys are the old app's exact keys`() {
        assertEquals("akon-money:metrics:projection-method:v1", PreferenceKeys.PROJECTION_METHOD)
        assertEquals("akon-money:metrics:projection-store:v1", PreferenceKeys.PROJECTION_STORE)
    }

    @Test
    fun `the method key stores the raw old strings, not JSON`() {
        assertEquals("weighted", ProjectionMethodCodec.encode(ProjectionMethod.Weighted))
        assertEquals("trailing", ProjectionMethodCodec.encode(ProjectionMethod.Trailing))
        assertEquals("linear", ProjectionMethodCodec.encode(ProjectionMethod.Linear))
        ProjectionMethod.entries.forEach {
            assertEquals(it, ProjectionMethodCodec.decode(ProjectionMethodCodec.encode(it)))
        }
    }

    @Test
    fun `a missing or unknown method reads as weighted like the old app`() {
        assertEquals(ProjectionMethod.Weighted, ProjectionMethodCodec.decode(null))
        assertEquals(ProjectionMethod.Weighted, ProjectionMethodCodec.decode("\"linear\""))
        assertEquals(ProjectionMethod.Weighted, ProjectionMethodCodec.decode("Linear"))
        assertEquals(ProjectionMethod.Weighted, ProjectionMethodCodec.decode(""))
    }

    @Test
    fun `the old store round trips byte for byte`() {
        val decoded = StoredProjectionsCodec.decode(OLD_STORE)
        assertEquals(listOf(OCT_ENTRY, NOV_ENTRY), decoded)
        assertEquals(OLD_STORE, StoredProjectionsCodec.encode(decoded))
    }

    @Test
    fun `numbers are written the way JSON stringify writes them`() {
        val entry = StoredProjection("2027-01", ProjectionMethod.Trailing, 0.0, 1.0E-7, 1.0E21, "2026-12-31")
        assertEquals(
            """[{"targetMonth":"2027-01","method":"trailing","central":0,"low":1e-7,"high":1e+21,""" +
                """"savedAt":"2026-12-31"}]""",
            StoredProjectionsCodec.encode(listOf(entry)),
        )
        assertEquals("[]", StoredProjectionsCodec.encode(emptyList()))
    }

    @Test
    fun `bad JSON and malformed entries read as nothing`() {
        assertEquals(emptyList(), StoredProjectionsCodec.decode(null))
        assertEquals(emptyList(), StoredProjectionsCodec.decode("not json"))
        assertEquals(emptyList(), StoredProjectionsCodec.decode("""{"targetMonth":"2026-10"}"""))
        assertEquals(
            listOf(NOV_ENTRY),
            StoredProjectionsCodec.decode(
                """[{"targetMonth":"2026-10","method":"median","central":1,"low":1,"high":1,"savedAt":"x"},""" +
                    """{"targetMonth":"2026-10","method":"linear","central":"1","low":1,"high":1,"savedAt":"x"},""" +
                    """{"targetMonth":"2026-11","method":"linear","central":38000,"low":31000.25,""" +
                    """"high":12345678.9,"savedAt":"2026-10-31"}]""",
            ),
        )
    }

    @Test
    fun `the report runs over the whole history with the saved method and maps every field`() = runTest {
        val store = ProjectionStore(extendedOut())
        store.appState[PreferenceKeys.PROJECTION_METHOD] = "linear"
        store.appState[PreferenceKeys.PROJECTION_STORE] = OLD_STORE
        val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val data = repository.projection().first()

        assertEquals(
            Triple("" to "", ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.LINEAR), 480),
            store.calls.single(),
        )
        assertEquals(ProjectionMethod.Linear, data.method)
        assertEquals(listOf(OCT_ENTRY, NOV_ENTRY), data.recorded)
        assertEquals(42, data.transactionCount)
        val nov = ProjectionPoint(YearMonth.parse("2026-11"), 33000.0, 30000.0, 36000.0)
        assertEquals(
            ProjectionReport(
                method = ProjectionMethod.Linear,
                actual =
                listOf(
                    MonthTotal(YearMonth.parse("2026-09"), 30000.0),
                    MonthTotal(YearMonth.parse("2026-10"), 32000.5),
                ),
                forecast = listOf(nov),
                nextMonth = nov,
                threeMonthAverage = 31000.25,
                directionPct = 6.45,
                byCategory = listOf(
                    CategoryProjection("Food", "#FF9500", listOf(1000.0, 1200.0), 1300.0, 1200.0, true),
                ),
            ),
            data.report,
        )
        assertEquals(
            YearEndReport(
                year = 2026,
                asOfDate = LocalDate.parse("2026-11-14"),
                asOfDay = 318,
                daysInYear = 365,
                ytd = 318000.0,
                projectedAnnual = 365000.0,
                spentPctOfProjection = 87.1,
                priorYearAnnual = 300000.0,
                traffic = TrafficLight.Red,
                pace = listOf(PacePoint(1, 1000.0, 900.0, null), PacePoint(365, null, 300000.0, 365000.0)),
                categories = listOf(YearEndCategory("Food", "#FF9500", 120000.0, 100000.0, 20.0, true)),
                remainingMonths =
                listOf(
                    RemainingMonth(YearMonth.parse("2026-11"), 14000.0, null),
                    RemainingMonth(YearMonth.parse("2026-12"), null, 31000.0),
                ),
            ),
            data.yearEnd,
        )
    }

    @Test
    fun `no year-end and no saved keys read as defaults`() = runTest {
        val store = ProjectionStore(extendedOut(yearEnd = null, count = 0))
        val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val data = repository.projection().first()
        assertEquals(ProjectionMethodInput.WEIGHTED, store.calls.single().second.projectionMethod)
        assertEquals(ProjectionMethod.Weighted, data.method)
        assertEquals(emptyList(), data.recorded)
        assertNull(data.yearEnd)
    }

    @Test
    fun `saving writes the old formats under the old keys`() = runTest {
        val store = ProjectionStore(extendedOut())
        val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.setMethod(ProjectionMethod.Trailing)
        repository.setRecorded(listOf(OCT_ENTRY, NOV_ENTRY))

        assertEquals("trailing", store.appState[PreferenceKeys.PROJECTION_METHOD])
        assertEquals(OLD_STORE, store.appState[PreferenceKeys.PROJECTION_STORE])
        assertEquals(ProjectionMethod.Trailing, repository.projection().first().method)
    }
}
