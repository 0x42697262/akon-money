package com.wineff.akonmoney.data.unusual

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.core.storeDate
import com.wineff.akonmoney.data.core.storeMonth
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
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.ffi.AnomalyBadgeOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.ProjectionMethodInput
import com.wineff.akonmoney.ffi.ReactivationLaneOut
import com.wineff.akonmoney.ffi.RollingAnomalyOut
import com.wineff.akonmoney.ffi.RollingLabelOut
import com.wineff.akonmoney.ffi.ZScoreAnomalyOut
import kotlinx.coroutines.flow.Flow

internal class UnusualRepositoryImpl(private val runner: CoreRunner) : UnusualRepository {
    override fun report(range: DateRange): Flow<UnusualSpending> = runner.observe {
        val options = ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.WEIGHTED)
        val out = store.extendedMetrics(
            range.from?.toString().orEmpty(),
            range.to?.toString().orEmpty(),
            options,
            zoneId(),
        )
        withNotes(out)
    }
}

private fun CoreSession.noteOf(id: Long): String = try {
    store.getExpense(id, zoneId()).notes
} catch (_: FfiException.NotFound) {
    ""
}

private fun CoreSession.notes(ids: List<Long>): Map<Long, String> =
    ids.distinct().take(UnusualSpending.NOTE_LIMIT).associateWith { noteOf(it) }

private fun CoreSession.withNotes(out: ExtendedReportOut): UnusualSpending =
    unusualSpending(out, notes(out.zScore.anomalies.map { it.id }), notes(out.rolling.anomalies.map { it.id }))

internal fun unusualSpending(
    out: ExtendedReportOut,
    expenseNotes: Map<Long, String> = emptyMap(),
    spikeNotes: Map<Long, String> = emptyMap(),
): UnusualSpending = UnusualSpending(
    transactionCount = out.transactionCount,
    expenses = out.zScore.anomalies.map { it.toDomain(expenseNotes[it.id].orEmpty()) },
    rates = out.zScore.monthlyRates.map { UnusualRate(storeMonth(it.month), it.flagged, it.total, it.rate) },
    baselinePct = out.zScore.baselinePct,
    heatMonths = out.zScore.heatmapMonths.map(::storeMonth),
    heatCategories = out.zScore.heatmapCategories,
    heat = out.zScore.heatmap.map { UnusualHeatCell(it.category, storeMonth(it.month), it.count) },
    spikes = out.rolling.anomalies.map { it.toDomain(spikeNotes[it.id].orEmpty()) },
    returns = out.rolling.reactivations.map { it.toDomain() },
    first = out.rolling.firstDate?.let(::storeDate),
    last = out.rolling.lastDate?.let(::storeDate),
)

private fun AnomalyBadgeOut.toDomain(): UnusualSeverity = when (this) {
    AnomalyBadgeOut.NOTABLE -> UnusualSeverity.Notable
    AnomalyBadgeOut.ANOMALY -> UnusualSeverity.Unusual
    AnomalyBadgeOut.EXTREME -> UnusualSeverity.Extreme
}

private fun RollingLabelOut.toDomain(): SpikeKind = when (this) {
    RollingLabelOut.SPIKE -> SpikeKind.Spike
    RollingLabelOut.FRESH_RETURN -> SpikeKind.FreshReturn
    RollingLabelOut.FRESH_SPIKE -> SpikeKind.FreshSpike
}

private fun ZScoreAnomalyOut.toDomain(note: String): UnusualExpense = UnusualExpense(
    id = id,
    date = storeDate(date),
    amountMinor = amountMinor,
    category = category,
    color = color,
    zScore = zScore,
    severity = badge.toDomain(),
    medianMinor = medianMinor,
    multipleOfMedian = multipleOfMedian,
    note = note,
)

private fun RollingAnomalyOut.toDomain(note: String): SpendingSpike = SpendingSpike(
    id = id,
    date = storeDate(date),
    amountMinor = amountMinor,
    category = category,
    color = color,
    rollingMedianMinor = rollingMedianMinor,
    last30MaxMinor = last30MaxMinor,
    gapDays = gapDays,
    ratioToMedian = ratioToMedian,
    ratioToMax = ratioToMax,
    kind = label.toDomain(),
    note = note,
)

private fun ReactivationLaneOut.toDomain(): ReturnLane = ReturnLane(
    category = category,
    color = color,
    periods = periods.map { ActivePeriod(storeDate(it.start), storeDate(it.end)) },
    marks = marks.map { ReturnMark(storeDate(it.date), it.gapDays) },
)
