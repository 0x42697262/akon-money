package com.wineff.akonmoney.data.unusual

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.ActivePeriod
import com.wineff.akonmoney.domain.report.ReturnLane
import com.wineff.akonmoney.domain.report.ReturnMark
import com.wineff.akonmoney.domain.report.SpendingSpike
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualExpense
import com.wineff.akonmoney.domain.report.UnusualHeatCell
import com.wineff.akonmoney.domain.report.UnusualRate
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.ffi.AnomalyBadgeOut
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.HeatmapCellOut
import com.wineff.akonmoney.ffi.ImpulseReportOut
import com.wineff.akonmoney.ffi.MomentumLabelOut
import com.wineff.akonmoney.ffi.MomentumReportOut
import com.wineff.akonmoney.ffi.MonthlyAnomalyRateOut
import com.wineff.akonmoney.ffi.ProjectionMethodInput
import com.wineff.akonmoney.ffi.ProjectionReportOut
import com.wineff.akonmoney.ffi.ReactivationLaneOut
import com.wineff.akonmoney.ffi.ReactivationMarkOut
import com.wineff.akonmoney.ffi.ReactivationPeriodOut
import com.wineff.akonmoney.ffi.RollingAnomalyOut
import com.wineff.akonmoney.ffi.RollingLabelOut
import com.wineff.akonmoney.ffi.RollingReportOut
import com.wineff.akonmoney.ffi.ScenarioReportOut
import com.wineff.akonmoney.ffi.TrendOut
import com.wineff.akonmoney.ffi.ZScoreAnomalyOut
import com.wineff.akonmoney.ffi.ZScoreReportOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private data class MetricsCall(val from: String, val to: String, val options: ExtendedOptionsInput, val zone: String)

private open class UnusualStore(val report: ExtendedReportOut, val notes: Map<Long, String>) : FakeStore() {
    val calls = mutableListOf<MetricsCall>()
    val noteLookups = mutableListOf<Long>()

    override fun extendedMetrics(
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zoneId: String,
    ): ExtendedReportOut {
        calls += MetricsCall(from, to, options, zoneId)
        return report
    }

    override fun getExpense(id: Long, zoneId: String): ExpenseRecordOut {
        noteLookups += id
        return record(id, notes[id] ?: throw FfiException.NotFound(FfiErrorCode.NotFound, "missing"))
    }
}

private fun record(id: Long, notes: String) = ExpenseRecordOut(
    id = id,
    amountMinor = 100,
    currencyCode = "PHP",
    currencyExponent = 2,
    notes = notes,
    spentAt = "2026-11-14T12:00:00+08:00",
    spentOn = "2026-11-14",
    createdAt = "c",
    updatedAt = "u",
    tags = listOf(),
    amountDisplay = "₱1",
    mainAmountMinor = 100,
    mainCurrencyCode = "PHP",
    mainAmountDisplay = "₱1",
    exchangeRate = "1",
    rateSource = "same",
    rateDate = "",
)

internal fun zAnomaly(id: Long, date: String, badge: AnomalyBadgeOut, multiple: Double? = 4.2) = ZScoreAnomalyOut(
    id = id,
    date = date,
    amountMinor = 252_000,
    category = "Eating Out",
    color = "#FF3B30",
    zScore = 3.4,
    badge = badge,
    meanMinor = 70_000,
    medianMinor = 60_000,
    stdMinor = 50_000,
    multipleOfMedian = multiple,
)

internal fun zScore(anomalies: List<ZScoreAnomalyOut>, rateMonth: String = "2026-10") = ZScoreReportOut(
    anomalies = anomalies,
    monthlyRates = listOf(MonthlyAnomalyRateOut(rateMonth, 1, 40, 2.5)),
    heatmapMonths = listOf("2026-10", "2026-11"),
    heatmapCategories = listOf("Eating Out"),
    heatmap = listOf(HeatmapCellOut("Eating Out", "2026-10", 1), HeatmapCellOut("Eating Out", "2026-11", 2)),
    baselinePct = 5.0,
)

internal fun rolling(anomalies: List<RollingAnomalyOut>) = RollingReportOut(
    anomalies = anomalies,
    categories = listOf("Eating Out"),
    seriesByCategory = emptyList(),
    reactivations =
    listOf(
        ReactivationLaneOut(
            "Gifts",
            "#FF2D55",
            listOf(
                ReactivationPeriodOut("2026-01-02", "2026-03-01"),
                ReactivationPeriodOut("2026-05-10", "2026-11-03"),
            ),
            listOf(ReactivationMarkOut("2026-05-10", 70)),
        ),
    ),
    firstDate = "2026-01-02",
    lastDate = "2026-11-14",
)

internal val SPIKE =
    RollingAnomalyOut(
        id = 9,
        date = "2026-11-03",
        amountMinor = 150_000,
        category = "Gifts",
        color = "#FF2D55",
        rollingMedianMinor = 40_000,
        last30MaxMinor = 45_000,
        gapDays = 70,
        ratioToMedian = 3.75,
        ratioToMax = 3.33,
        flagsBoth = true,
        label = RollingLabelOut.FRESH_SPIKE,
    )

internal fun extendedOut(zScore: ZScoreReportOut, rolling: RollingReportOut, count: Long = 42) = ExtendedReportOut(
    transactionCount = count,
    zScore = zScore,
    rolling = rolling,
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
    projection = ProjectionReportOut(
        ProjectionMethodInput.WEIGHTED,
        emptyList(),
        emptyList(),
        null,
        0L,
        0.0,
        emptyList(),
    ),
    yearEnd = null,
    scenarios = ScenarioReportOut(emptyList(), 0L, 0L, emptyList()),
    insights = emptyList(),
)

class UnusualRepositoryTest {
    @Test
    fun `the report runs over the picked range with the default options and maps every field`() = runTest {
        val anomalies =
            listOf(
                zAnomaly(7, "2026-11-12", AnomalyBadgeOut.EXTREME),
                zAnomaly(5, "2026-10-02", AnomalyBadgeOut.ANOMALY, multiple = null),
                zAnomaly(3, "2026-09-30", AnomalyBadgeOut.NOTABLE),
            )
        val store =
            UnusualStore(
                extendedOut(zScore(anomalies), rolling(listOf(SPIKE))),
                mapOf(7L to "Birthday dinner", 5L to "", 3L to "Team lunch", 9L to "Gift for mom"),
            )
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val report =
            repository.report(DateRange(LocalDate.parse("2026-01-01"), LocalDate.parse("2026-11-30"))).first()

        assertEquals(
            MetricsCall(
                "2026-01-01",
                "2026-11-30",
                ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.WEIGHTED),
                "Asia/Manila",
            ),
            store.calls.single(),
        )
        assertEquals(42, report.transactionCount)
        assertEquals(
            UnusualExpense(
                7,
                LocalDate.parse("2026-11-12"),
                252_000,
                "Eating Out",
                "#FF3B30",
                3.4,
                UnusualSeverity.Extreme,
                60_000,
                4.2,
                "Birthday dinner",
            ),
            report.expenses.first(),
        )
        assertEquals(
            listOf(UnusualSeverity.Extreme, UnusualSeverity.Unusual, UnusualSeverity.Notable),
            report.expenses.map { it.severity },
        )
        assertEquals(listOf("Birthday dinner", "", "Team lunch"), report.expenses.map { it.note })
        assertEquals(null, report.expenses[1].multipleOfMedian)
        assertEquals(listOf(UnusualRate(YearMonth.parse("2026-10"), 1, 40, 2.5)), report.rates)
        assertEquals(5.0, report.baselinePct)
        assertEquals(listOf(YearMonth.parse("2026-10"), YearMonth.parse("2026-11")), report.heatMonths)
        assertEquals(listOf("Eating Out"), report.heatCategories)
        assertEquals(
            listOf(
                UnusualHeatCell("Eating Out", YearMonth.parse("2026-10"), 1),
                UnusualHeatCell("Eating Out", YearMonth.parse("2026-11"), 2),
            ),
            report.heat,
        )
        assertEquals(
            listOf(
                SpendingSpike(
                    9,
                    LocalDate.parse("2026-11-03"),
                    150_000,
                    "Gifts",
                    "#FF2D55",
                    40_000,
                    45_000,
                    70,
                    3.75,
                    3.33,
                    SpikeKind.FreshSpike,
                    "Gift for mom",
                ),
            ),
            report.spikes,
        )
        assertEquals(
            listOf(
                ReturnLane(
                    "Gifts",
                    "#FF2D55",
                    listOf(
                        ActivePeriod(LocalDate.parse("2026-01-02"), LocalDate.parse("2026-03-01")),
                        ActivePeriod(LocalDate.parse("2026-05-10"), LocalDate.parse("2026-11-03")),
                    ),
                    listOf(ReturnMark(LocalDate.parse("2026-05-10"), 70)),
                ),
            ),
            report.returns,
        )
        assertEquals(LocalDate.parse("2026-01-02"), report.first)
        assertEquals(LocalDate.parse("2026-11-14"), report.last)
    }

    @Test
    fun `a malformed month from the store fails the report with its code`() = runTest {
        val store = UnusualStore(extendedOut(zScore(emptyList(), rateMonth = "bad"), rolling(emptyList())), emptyMap())
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val failure = assertFailsWith<DomainError> { repository.report(DateRange()).first() }

        assertEquals(ErrorCode.StoredDataMalformed, failure.code)
    }

    @Test
    fun `a storage failure on a note lookup fails the report instead of hiding it`() = runTest {
        val store =
            object : UnusualStore(extendedOut(zScore(emptyList()), rolling(listOf(SPIKE))), emptyMap()) {
                override fun getExpense(id: Long, zoneId: String): ExpenseRecordOut =
                    throw FfiException.Storage(FfiErrorCode.StorageFailed, "disk")
            }
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val failure = assertFailsWith<DomainError> { repository.report(DateRange()).first() }

        assertEquals(ErrorCode.StorageFailed, failure.code)
    }

    @Test
    fun `an open range asks for the whole history`() = runTest {
        val store = UnusualStore(extendedOut(zScore(emptyList()), rolling(emptyList()), count = 0), emptyMap())
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val report = repository.report(DateRange()).first()

        assertEquals("" to "", store.calls.single().let { it.from to it.to })
        assertEquals(0, report.transactionCount)
        assertEquals(emptyList(), store.noteLookups)
    }

    @Test
    fun `labels map to their kinds and a missing expense reads as an empty note`() = runTest {
        val spikes =
            listOf(
                SPIKE.copy(id = 1, label = RollingLabelOut.SPIKE, gapDays = null),
                SPIKE.copy(id = 2, label = RollingLabelOut.FRESH_RETURN),
            )
        val store = UnusualStore(extendedOut(zScore(emptyList()), rolling(spikes)), mapOf(1L to "Concert"))
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val report = repository.report(DateRange()).first()

        assertEquals(listOf(SpikeKind.Spike, SpikeKind.FreshReturn), report.spikes.map { it.kind })
        assertEquals(listOf("Concert", ""), report.spikes.map { it.note })
        assertEquals(null, report.spikes.first().gapDays)
    }

    @Test
    fun `notes are looked up only for the rows a list can show`() = runTest {
        val many = (1L..(UnusualSpending.NOTE_LIMIT + 5)).map { zAnomaly(it, "2026-11-01", AnomalyBadgeOut.NOTABLE) }
        val store =
            UnusualStore(extendedOut(zScore(many), rolling(emptyList())), many.associate { it.id to "n" + it.id })
        val repository = UnusualRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val report = repository.report(DateRange()).first()

        assertEquals(UnusualSpending.NOTE_LIMIT + 5, report.expenses.size)
        assertEquals(UnusualSpending.NOTE_LIMIT, store.noteLookups.size)
        assertEquals("", report.expenses.last().note)
    }
}
