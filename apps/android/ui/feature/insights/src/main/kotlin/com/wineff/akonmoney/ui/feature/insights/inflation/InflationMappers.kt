package com.wineff.akonmoney.ui.feature.insights.inflation

import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.feature.insights.ChartBar
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs

internal fun inflationMoney(minor: Long, currency: CurrencyFormat): String =
    formatMoney(minor, currency, FractionMode.Never)

internal fun stepAmount(minor: Long, currency: CurrencyFormat): String = formatMoney(minor, currency)

internal fun roundedPercent(ratio: Double): BigDecimal = BigDecimal
    .valueOf(abs(ratio))
    .movePointRight(InflationConstants.PERCENT_SCALE)
    .setScale(0, RoundingMode.HALF_UP)

internal fun percentText(ratio: Double): String =
    roundedPercent(ratio).toPlainString() + InflationConstants.PERCENT_SIGN

internal fun ratioText(ratio: Double): String =
    BigDecimal.valueOf(ratio).setScale(InflationConstants.RATIO_DECIMALS, RoundingMode.HALF_UP).toPlainString()

internal fun spendingChange(multiplier: Double): SpendingChange {
    val delta = multiplier - 1
    val trend =
        when {
            roundedPercent(delta).signum() == 0 -> SpendingTrend.Flat
            delta > 0 -> SpendingTrend.Up
            else -> SpendingTrend.Down
        }
    return SpendingChange(trend, percentText(delta))
}

internal fun inflationHeadline(report: InflationReport, currency: CurrencyFormat): InflationHeadline {
    val share = report.shareOfRaise
    val extra = report.extraSpendingPerMonthMinor
    val raise = report.raisePerMonthMinor
    return when {
        share != null && extra >= 0 ->
            InflationHeadline.ShareOfRaise(
                percentText(share),
                inflationMoney(extra, currency),
                inflationMoney(raise, currency),
            )

        share != null -> InflationHeadline.SpendingFell(
            inflationMoney(-extra, currency),
            inflationMoney(raise, currency),
        )

        raise < 0 ->
            InflationHeadline.IncomeDown(
                percentText(1 - report.incomeMultiplier),
                spendingChange(report.spendingMultiplier),
            )

        else -> InflationHeadline.IncomeFlat(spendingChange(report.spendingMultiplier))
    }
}

internal fun incomeChange(report: InflationReport): IncomeChange = when {
    report.raisePerMonthMinor > 0 -> IncomeChange.Raise
    report.raisePerMonthMinor < 0 -> IncomeChange.PayCut
    else -> IncomeChange.Unchanged
}

internal fun inflationReportUi(report: InflationReport, currency: CurrencyFormat): InflationReportUi =
    InflationReportUi(
        changeMonth = report.changeMonth,
        change = incomeChange(report),
        headline = inflationHeadline(report, currency),
        tier = report.tier,
        ratio = ratioText(report.inflationRatio),
        beforeAverage = inflationMoney(report.beforeAvgMinor, currency),
        afterAverage = inflationMoney(report.afterAvgMinor, currency),
        bars =
        report.months.mapIndexed { index, month ->
            ChartBar(
                key = month.month.toString(),
                value = month.spentMinor.toDouble(),
                highlighted = index >= report.changeIndex,
                amount = inflationMoney(month.spentMinor, currency),
            )
        },
        changeIndex = report.changeIndex,
    )

internal fun inflationBody(result: LifestyleInflation, currency: CurrencyFormat): InflationBody = when (result) {
    LifestyleInflation.NeedsIncome -> InflationBody.Empty
    is LifestyleInflation.NotEnoughData -> InflationBody.NotEnoughData(result.changeMonth, result.monthsMissing)
    is LifestyleInflation.Ready -> InflationBody.Report(inflationReportUi(result.report, currency))
}

internal fun inflationSummary(result: LifestyleInflation, currency: CurrencyFormat): InflationSummary = when (result) {
    LifestyleInflation.NeedsIncome -> InflationSummary.NeedsIncome

    is LifestyleInflation.NotEnoughData -> InflationSummary.NotEnoughData

    is LifestyleInflation.Ready ->
        InflationSummary.Ready(result.report.tier, inflationHeadline(result.report, currency))
}

internal fun stepRows(steps: List<IncomeStep>, currency: CurrencyFormat): List<IncomeStepUi> =
    steps.sortedByDescending { it.from }.map { IncomeStepUi(it.from, stepAmount(it.amountMinor, currency)) }
