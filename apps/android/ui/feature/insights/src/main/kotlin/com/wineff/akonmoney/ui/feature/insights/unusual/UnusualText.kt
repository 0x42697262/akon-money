package com.wineff.akonmoney.ui.feature.insights.unusual

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.report.SpikeKind
import com.wineff.akonmoney.domain.report.UnusualSeverity
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.core.format.DateFormats
import com.wineff.akonmoney.ui.core.format.DateSkeleton
import com.wineff.akonmoney.ui.core.util.currentLocale
import com.wineff.akonmoney.ui.feature.insights.R
import java.time.LocalDate
import java.time.YearMonth

@Composable
fun unusualSummaryText(summary: UnusualSummary): String = when (summary) {
    UnusualSummary.NotEnoughData -> stringResource(R.string.unusual_entry_empty)

    UnusualSummary.Quiet -> stringResource(R.string.unusual_entry_quiet)

    is UnusualSummary.ThisMonth ->
        pluralStringResource(R.plurals.unusual_entry_this_month, summary.count, summary.count)

    is UnusualSummary.Failed -> errorMessage(summary.code)
}

@StringRes
fun severityLabel(severity: UnusualSeverity): Int = when (severity) {
    UnusualSeverity.Notable -> R.string.unusual_badge_notable
    UnusualSeverity.Unusual -> R.string.unusual_badge_unusual
    UnusualSeverity.Extreme -> R.string.unusual_badge_extreme
}

@StringRes
fun spikeLabel(kind: SpikeKind): Int = when (kind) {
    SpikeKind.Spike -> R.string.unusual_kind_spike
    SpikeKind.FreshReturn -> R.string.unusual_kind_fresh_return
    SpikeKind.FreshSpike -> R.string.unusual_kind_fresh_spike
}

@Composable
internal fun unusualDate(date: LocalDate, reference: LocalDate?): String {
    val skeleton = if (date.year == (reference ?: date).year) DateSkeleton.Day else DateSkeleton.DayYear
    return DateFormats.format(date, skeleton, currentLocale())
}

@Composable
internal fun unusualMonth(month: YearMonth): String =
    DateFormats.format(month, DateSkeleton.ShortMonthYear, currentLocale())

@Composable
internal fun rowDetail(row: UnusualRowUi, reference: LocalDate?): String {
    val detail =
        row.multiple?.let { stringResource(R.string.unusual_multiple, it, row.tag.name, row.median) }
            ?: stringResource(R.string.unusual_larger, row.tag.name, row.median)
    return stringResource(R.string.unusual_row_line, unusualDate(row.date, reference), detail)
}

@Composable
internal fun spikeDetail(row: SpikeRowUi, reference: LocalDate?): String {
    val ratio = row.ratio?.let { stringResource(R.string.unusual_spike_ratio, it, row.baseline) }
    val gap = row.gapDays?.let { pluralStringResource(R.plurals.unusual_spike_return, it.toInt(), it.toInt()) }
    val detail =
        when {
            ratio != null && gap != null -> stringResource(R.string.unusual_spike_both, gap, ratio)
            else -> ratio ?: gap.orEmpty()
        }
    return if (detail.isEmpty()) {
        unusualDate(row.date, reference)
    } else {
        stringResource(R.string.unusual_row_line, unusualDate(row.date, reference), detail)
    }
}
