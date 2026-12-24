package com.wineff.akonmoney.data.impulse

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.ImpulseDayPart
import com.wineff.akonmoney.domain.report.ImpulseMonth
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.report.ImpulseRules
import com.wineff.akonmoney.domain.report.ImpulseTag
import com.wineff.akonmoney.domain.report.ImpulseTimeCell
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.domain.report.ImpulseWeekdayTotal
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.ffi.ImpulseDayPartOut
import com.wineff.akonmoney.ffi.ImpulseMonthOut
import com.wineff.akonmoney.ffi.ImpulseOptionsInput
import com.wineff.akonmoney.ffi.ImpulseOut
import com.wineff.akonmoney.ffi.ImpulseTagOut
import com.wineff.akonmoney.ffi.ImpulseTimeCellOut
import com.wineff.akonmoney.ffi.ImpulseTrendOut
import com.wineff.akonmoney.ffi.ImpulseWeekdayTotalOut
import kotlinx.coroutines.flow.Flow
import java.time.DayOfWeek
import java.time.YearMonth

internal class ImpulseRepositoryImpl(private val runner: CoreRunner) : ImpulseRepository {
    override fun report(range: DateRange, options: ImpulseOptions): Flow<ImpulseReport> = runner.observe {
        val out = store.impulse(
            range.from?.toString().orEmpty(),
            range.to?.toString().orEmpty(),
            ImpulseOptionsInput(options.thresholdMinor, options.tagIds),
            zoneId(),
        )
        impulseReport(out)
    }
}

internal fun impulseReport(out: ImpulseOut): ImpulseReport = ImpulseReport(
    rules =
    ImpulseRules(
        percentile = out.rules.percentile,
        stepMinor = out.rules.stepMinor,
        floorMinor = out.rules.floorMinor,
        capMinor = out.rules.capMinor,
        fallbackMinor = out.rules.fallbackMinor,
        flatBandPts = out.rules.flatBandPts,
        dayPartEndHours = out.rules.dayPartEndHours.map { it.toInt() },
    ),
    thresholdMinor = out.thresholdMinor,
    autoThresholdMinor = out.autoThresholdMinor,
    tagIds = out.tagIds,
    defaultTagIds = out.defaultTagIds,
    usesDefaultTags = out.usesDefaultTags,
    historyCount = out.historyCount.toInt(),
    transactionCount = out.transactionCount.toInt(),
    current = out.current?.toDomain(),
    previous = out.previous?.toDomain(),
    trend = out.trend.toDomain(),
    trendDeltaPts = out.trendDeltaPts,
    trendPoints = out.trendPoints.toInt(),
    averageMinor = out.averageMinor,
    topTags = out.topTags.map { it.toDomain() },
    months = out.months.map { it.toDomain() },
    weekdays = out.weekdays.map { it.toDomain() },
    heat = out.heat.map { it.toDomain() },
    periodCount = out.periodCount.toInt(),
    periodTotalMinor = out.periodTotalMinor,
    untimedCount = out.untimedCount.toInt(),
)

private fun ImpulseTrendOut.toDomain(): ImpulseTrend = when (this) {
    ImpulseTrendOut.UP -> ImpulseTrend.Up
    ImpulseTrendOut.DOWN -> ImpulseTrend.Down
    ImpulseTrendOut.FLAT -> ImpulseTrend.Flat
    ImpulseTrendOut.NO_EARLIER -> ImpulseTrend.NoEarlier
}

private fun ImpulseDayPartOut.toDomain(): ImpulseDayPart = when (this) {
    ImpulseDayPartOut.NIGHT -> ImpulseDayPart.Night
    ImpulseDayPartOut.MORNING -> ImpulseDayPart.Morning
    ImpulseDayPartOut.AFTERNOON -> ImpulseDayPart.Afternoon
    ImpulseDayPartOut.EVENING -> ImpulseDayPart.Evening
}

private fun ImpulseMonthOut.toDomain(): ImpulseMonth =
    ImpulseMonth(YearMonth.parse(month), smallCount.toInt(), purchaseCount.toInt(), smallTotalMinor, ratePct)

private fun ImpulseTagOut.toDomain(): ImpulseTag = ImpulseTag(tagId, name, color, count.toInt(), totalMinor)

private fun ImpulseWeekdayTotalOut.toDomain(): ImpulseWeekdayTotal =
    ImpulseWeekdayTotal(DayOfWeek.of(isoWeekday.toInt()), count.toInt(), totalMinor)

private fun ImpulseTimeCellOut.toDomain(): ImpulseTimeCell =
    ImpulseTimeCell(DayOfWeek.of(isoWeekday.toInt()), part.toDomain(), count.toInt(), totalMinor)
