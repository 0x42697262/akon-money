package com.wineff.akonmoney.data.momentum

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.storeDate
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.MomentumBin
import com.wineff.akonmoney.domain.report.MomentumCategoryAverage
import com.wineff.akonmoney.domain.report.MomentumDay
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumOtherBuy
import com.wineff.akonmoney.domain.report.MomentumPurchase
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MomentumRules
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.ffi.MomentumBinOut
import com.wineff.akonmoney.ffi.MomentumCategoryAverageOut
import com.wineff.akonmoney.ffi.MomentumDayOut
import com.wineff.akonmoney.ffi.MomentumOptionsInput
import com.wineff.akonmoney.ffi.MomentumOtherBuyOut
import com.wineff.akonmoney.ffi.MomentumOut
import com.wineff.akonmoney.ffi.MomentumPurchaseOut
import com.wineff.akonmoney.ffi.MomentumVerdictOut
import kotlinx.coroutines.flow.Flow

internal class MomentumRepositoryImpl(private val runner: CoreRunner) : MomentumRepository {
    override fun report(range: DateRange, options: MomentumOptions): Flow<MomentumReport> = runner.observe {
        val out = store.momentum(
            range.from?.toString().orEmpty(),
            range.to?.toString().orEmpty(),
            MomentumOptionsInput(options.thresholdMinor, options.excludedTagIds),
            zoneId(),
        )
        momentumReport(out)
    }
}

internal fun momentumReport(out: MomentumOut): MomentumReport = MomentumReport(
    rules =
    MomentumRules(
        floorMinor = out.rules.floorMinor,
        topPercent = out.rules.topPercent,
        busierAt = out.rules.busierAt,
        quieterAt = out.rules.quieterAt,
        minCounted = out.rules.minCounted.toInt(),
        windowDays = out.rules.windowDays.toInt(),
    ),
    verdict = out.verdict.toDomain(),
    averageRatio = out.averageRatio,
    changePct = out.changePct,
    thresholdMinor = out.thresholdMinor,
    autoThresholdMinor = out.autoThresholdMinor,
    normalWeekMinor = out.normalWeekMinor,
    normalDayMinor = out.normalDayMinor,
    transactionCount = out.transactionCount.toInt(),
    countedCount = out.countedCount.toInt(),
    stillCountingCount = out.stillCountingCount.toInt(),
    events = out.events.map { it.toDomain() },
    bins = out.bins.map { it.toDomain() },
    byCategory = out.byCategory.map { it.toDomain() },
)

private fun MomentumVerdictOut.toDomain(): MomentumVerdict = when (this) {
    MomentumVerdictOut.BUSIER -> MomentumVerdict.Busier
    MomentumVerdictOut.QUIETER -> MomentumVerdict.Quieter
    MomentumVerdictOut.SAME -> MomentumVerdict.Same
    MomentumVerdictOut.NOT_ENOUGH -> MomentumVerdict.NotEnough
}

private fun MomentumDayOut.toDomain(): MomentumDay = MomentumDay(storeDate(date), totalMinor, otherBigMinor, future)

private fun MomentumOtherBuyOut.toDomain(): MomentumOtherBuy =
    MomentumOtherBuy(id, storeDate(date), amountMinor, tagId, category, color)

private fun MomentumPurchaseOut.toDomain(): MomentumPurchase = MomentumPurchase(
    id = id,
    date = storeDate(date),
    amountMinor = amountMinor,
    tagId = tagId,
    category = category,
    color = color,
    tags = tags,
    beforeTotalMinor = beforeTotalMinor,
    afterTotalMinor = afterTotalMinor,
    baselineWeekMinor = baselineWeekMinor,
    ratio = ratio,
    stillCounting = stillCounting,
    daysElapsed = daysElapsed.toInt(),
    before = before.map { it.toDomain() },
    after = after.map { it.toDomain() },
    others = others.map { it.toDomain() },
    othersTotalMinor = othersTotalMinor,
)

private fun MomentumBinOut.toDomain(): MomentumBin = MomentumBin(minRatio, maxRatio, count.toInt())

private fun MomentumCategoryAverageOut.toDomain(): MomentumCategoryAverage =
    MomentumCategoryAverage(tagId, category, color, count.toInt(), averageRatio)
