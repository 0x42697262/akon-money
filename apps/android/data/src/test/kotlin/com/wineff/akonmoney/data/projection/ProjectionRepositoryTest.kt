package com.wineff.akonmoney.data.projection

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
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
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

private const val OLD_STORE =
    """[{"targetMonth":"2026-10","method":"weighted","central":45678.91234567891,"low":40123.5,""" +
        """"high":51234.32469135782,"savedAt":"2026-09-30"},{"targetMonth":"2026-11","method":"linear",""" +
        """"central":38000,"low":31000.25,"high":12345678.9,"savedAt":"2026-10-31"}]"""

private val OCT_ENTRY =
    LegacyProjection("2026-10", ProjectionMethod.Weighted, 45678.91234567891, 40123.5, 51234.32469135782, "2026-09-30")
private val NOV_ENTRY =
    LegacyProjection("2026-11", ProjectionMethod.Linear, 38000.0, 31000.25, 12345678.9, "2026-10-31")
private val OCT_STORED =
    StoredProjection("2026-10", ProjectionMethod.Weighted, 4_567_891, 4_012_350, 5_123_432, "2026-09-30")
private val NOV_STORED =
    StoredProjection("2026-11", ProjectionMethod.Linear, 3_800_000, 3_100_025, 1_234_567_890, "2026-10-31")

private class ProjectionStore(val report: ExtendedReportOut) : FakeStore() {
    val calls = mutableListOf<Triple<Pair<String, String>, ExtendedOptionsInput, String>>()

    override fun extendedMetrics(
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zoneId: String,
    ): ExtendedReportOut {
        calls += Triple(from to to, options, zoneId)
        return report
    }
}

private fun projectionOut() = ProjectionReportOut(
    method = ProjectionMethodInput.LINEAR,
    actual = listOf(MonthlyTotalOut("2026-09", 3_000_000), MonthlyTotalOut("2026-10", 3_200_050)),
    forecast = listOf(ProjectionPointOut("2026-11", 3_300_000, 3_000_000, 3_600_000)),
    nextMonth = ProjectionPointOut("2026-11", 3_300_000, 3_000_000, 3_600_000),
    threeMonthAverageMinor = 3_100_025,
    directionPct = 6.45,
    byCategory = listOf(CategoryProjectionOut("Food", "#FF9500", listOf(100_000, 120_000), 130_000, 120_000, true)),
)

private fun yearEndOut() = YearEndReportOut(
    year = 2026,
    asOfDate = "2026-11-14",
    asOfDay = 318u,
    daysInYear = 365u,
    ytdMinor = 31_800_000,
    projectedAnnualMinor = 36_500_000,
    spentPctOfProjection = 87.1,
    priorYearAnnualMinor = 30_000_000,
    traffic = TrafficLightOut.RED,
    dailyRunRateMinor = 100_000,
    monthlyRunRateMinor = 3_041_667,
    pace = listOf(PacePointOut(1u, 100_000, 90_000, null), PacePointOut(365u, null, 30_000_000, 36_500_000)),
    categories = listOf(YearEndCategoryOut("Food", "#FF9500", 12_000_000, 10_000_000, 20.0, true)),
    remainingMonths =
    listOf(RemainingMonthOut("2026-11", 1_400_000, null), RemainingMonthOut("2026-12", null, 3_100_000)),
)

private fun extendedOut(yearEnd: YearEndReportOut? = yearEndOut(), count: Long = 42) = ExtendedReportOut(
    transactionCount = count,
    zScore = ZScoreReportOut(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0.0),
    rolling = RollingReportOut(emptyList(), emptyList(), emptyList(), emptyList(), null, null),
    impulse =
    ImpulseReportOut(
        0L,
        0L,
        emptyList(),
        emptyList(),
        "",
        0.0,
        0L,
        0,
        0L,
        TrendOut.FLAT,
        0.0,
        emptyList(),
        emptyList(),
        emptyList(),
        emptyList(),
    ),
    momentum = MomentumReportOut(MomentumLabelOut.NEUTRAL, 0.0, 0.0, 0L, 0L, emptyList(), emptyList(), emptyList()),
    projection = projectionOut(),
    yearEnd = yearEnd,
    scenarios = ScenarioReportOut(emptyList(), 0L, 0L, emptyList()),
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
        val entry = LegacyProjection("2027-01", ProjectionMethod.Trailing, 0.0, 1.0E-7, 1.0E21, "2026-12-31")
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
            Triple("" to "", ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.LINEAR), "Asia/Manila"),
            store.calls.single(),
        )
        assertEquals(ProjectionMethod.Linear, data.method)
        assertEquals(listOf(OCT_STORED, NOV_STORED), data.recorded)
        assertEquals(42, data.transactionCount)
        val nov = ProjectionPoint(YearMonth.parse("2026-11"), 3_300_000, 3_000_000, 3_600_000)
        assertEquals(
            ProjectionReport(
                method = ProjectionMethod.Linear,
                actual =
                listOf(
                    MonthTotal(YearMonth.parse("2026-09"), 3_000_000),
                    MonthTotal(YearMonth.parse("2026-10"), 3_200_050),
                ),
                forecast = listOf(nov),
                nextMonth = nov,
                threeMonthAverageMinor = 3_100_025,
                directionPct = 6.45,
                byCategory = listOf(
                    CategoryProjection("Food", "#FF9500", listOf(100_000, 120_000), 130_000, 120_000, true),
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
                ytdMinor = 31_800_000,
                projectedAnnualMinor = 36_500_000,
                spentPctOfProjection = 87.1,
                priorYearAnnualMinor = 30_000_000,
                traffic = TrafficLight.Red,
                pace = listOf(PacePoint(1, 100_000, 90_000, null), PacePoint(365, null, 30_000_000, 36_500_000)),
                categories = listOf(YearEndCategory("Food", "#FF9500", 12_000_000, 10_000_000, 20.0, true)),
                remainingMonths =
                listOf(
                    RemainingMonth(YearMonth.parse("2026-11"), 1_400_000, null),
                    RemainingMonth(YearMonth.parse("2026-12"), null, 3_100_000),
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

        store.appState[PreferenceKeys.PROJECTION_STORE] = StoredProjectionsCodec.encode(listOf(OCT_ENTRY))

        repository.setMethod(ProjectionMethod.Trailing)
        repository.record(NOV_STORED)

        assertEquals("trailing", store.appState[PreferenceKeys.PROJECTION_METHOD])
        assertEquals(OLD_STORE, store.appState[PreferenceKeys.PROJECTION_STORE])
        assertEquals(ProjectionMethod.Trailing, repository.projection().first().method)
    }

    @Test
    fun `recording replaces the same month and method and appends at the end`() {
        val weightedOct = OCT_ENTRY
        val linearOct = OCT_ENTRY.copy(method = ProjectionMethod.Linear, central = 200.0)
        val weightedNov = NOV_ENTRY.copy(method = ProjectionMethod.Weighted)
        val again = OCT_ENTRY.copy(central = 150.0, savedAt = "2026-10-01")

        val result = StoredProjectionsCodec.record(listOf(weightedOct, linearOct, weightedNov), again)

        assertEquals(listOf(linearOct, weightedNov, again), result)
        assertEquals(listOf(weightedOct, linearOct), StoredProjectionsCodec.record(listOf(weightedOct), linearOct))
    }

    @Test
    fun `recording keeps the old entries byte for byte and writes the new one in major units`() = runTest {
        val store = ProjectionStore(extendedOut())
        store.appState[PreferenceKeys.PROJECTION_STORE] = OLD_STORE
        val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        repository.record(StoredProjection("2026-12", ProjectionMethod.Trailing, 3_312_345, 3_000_001, 3_600_000, "x"))

        assertEquals(
            OLD_STORE.dropLast(1) +
                """,{"targetMonth":"2026-12","method":"trailing","central":33123.45,"low":30000.01,""" +
                """"high":36000,"savedAt":"x"}]""",
            store.appState[PreferenceKeys.PROJECTION_STORE],
        )
    }

    @Test
    fun `recording refuses a malformed saved value and leaves it as it was`() = runTest {
        val malformed =
            listOf(
                "not json",
                """{"targetMonth":"2026-10"}""",
                """[{"targetMonth":"2026-10","method":"median","central":1,"low":1,"high":1,"savedAt":"x"}]""",
            )
        malformed.forEach { raw ->
            val store = ProjectionStore(extendedOut())
            store.appState[PreferenceKeys.PROJECTION_STORE] = raw
            val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

            val refused = assertFailsWith<DomainError.StoredValueMalformed> { repository.record(NOV_STORED) }

            assertEquals(ErrorCode.StoredValueMalformed, refused.code)
            assertEquals(raw, store.appState[PreferenceKeys.PROJECTION_STORE])
        }
    }

    @Test
    fun `recorded values read in the main currency's minor units`() = runTest {
        val store = ProjectionStore(extendedOut())
        store.mainCode = "JPY"
        store.appState[PreferenceKeys.PROJECTION_STORE] = OLD_STORE
        val repository = ProjectionRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val recorded = repository.projection().first().recorded

        assertEquals(listOf(45_679L, 38_000L), recorded.map { it.centralMinor })
    }
}
