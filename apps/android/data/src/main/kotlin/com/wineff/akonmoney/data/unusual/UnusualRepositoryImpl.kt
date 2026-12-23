package com.wineff.akonmoney.data.unusual

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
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
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

internal class UnusualRepositoryImpl(private val runner: CoreRunner) : UnusualRepository {
    override fun report(range: DateRange): Flow<UnusualSpending> = runner.observe {
        val options = ExtendedOptionsInput(null, emptyList(), ProjectionMethodInput.WEIGHTED)
        val out = store.extendedMetrics(
            range.from?.toString().orEmpty(),
            range.to?.toString().orEmpty(),
            options,
            zoneMinutes(),
        )
        toDomain(out)
    }
}

private fun CoreSession.noteOf(id: Long): String = try {
    store.getExpense(id).notes
} catch (_: FfiException) {
    ""
}

private fun CoreSession.notes(ids: List<Long>): Map<Long, String> =
    ids.distinct().take(UnusualSpending.NOTE_LIMIT).associateWith { noteOf(it) }

private fun CoreSession.toDomain(out: ExtendedReportOut): UnusualSpending {
    val expenseNotes = notes(out.zScore.anomalies.map { it.id })
    val spikeNotes = notes(out.rolling.anomalies.map { it.id })
    return UnusualSpending(
        transactionCount = out.transactionCount,
        expenses = out.zScore.anomalies.mapNotNull { it.toDomain(expenseNotes[it.id].orEmpty()) },
        rates =
        out.zScore.monthlyRates.mapNotNull { row ->
            monthOrNull(row.month)?.let { UnusualRate(it, row.flagged, row.total, row.rate) }
        },
        baselinePct = out.zScore.baselinePct,
        heatMonths = out.zScore.heatmapMonths.mapNotNull(::monthOrNull),
        heatCategories = out.zScore.heatmapCategories,
        heat =
        out.zScore.heatmap.mapNotNull { cell ->
            monthOrNull(cell.month)?.let { UnusualHeatCell(cell.category, it, cell.count) }
        },
        spikes = out.rolling.anomalies.mapNotNull { it.toDomain(spikeNotes[it.id].orEmpty()) },
        returns = out.rolling.reactivations.map { it.toDomain() },
        first = out.rolling.firstDate?.let(::dateOrNull),
        last = out.rolling.lastDate?.let(::dateOrNull),
    )
}

private fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}

private fun dateOrNull(text: String): LocalDate? = try {
    LocalDate.parse(text)
} catch (_: DateTimeParseException) {
    null
}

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

private fun ZScoreAnomalyOut.toDomain(note: String): UnusualExpense? = dateOrNull(date)?.let {
    UnusualExpense(id, it, amount, category, color, z, badge.toDomain(), median, multipleOfMedian, note)
}

private fun RollingAnomalyOut.toDomain(note: String): SpendingSpike? = dateOrNull(date)?.let {
    SpendingSpike(
        id = id,
        date = it,
        amount = amount,
        category = category,
        color = color,
        rollingMedian = rollingMedian,
        last30Max = last30Max,
        gapDays = gapDays,
        ratioToMedian = ratioToMedian,
        ratioToMax = ratioToMax,
        kind = label.toDomain(),
        note = note,
    )
}

private fun ReactivationLaneOut.toDomain(): ReturnLane = ReturnLane(
    category = category,
    color = color,
    periods =
    periods.mapNotNull { period ->
        val start = dateOrNull(period.start)
        val end = dateOrNull(period.end)
        if (start != null && end != null) ActivePeriod(start, end) else null
    },
    marks = marks.mapNotNull { mark -> dateOrNull(mark.date)?.let { ReturnMark(it, mark.gapDays) } },
)
