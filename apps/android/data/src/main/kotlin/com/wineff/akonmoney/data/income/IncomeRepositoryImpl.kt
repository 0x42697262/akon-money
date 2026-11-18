package com.wineff.akonmoney.data.income

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.InflationReport
import com.wineff.akonmoney.domain.report.InflationTier
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MonthSpending
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.ffi.IncomeStepInput
import com.wineff.akonmoney.ffi.InflationTierOut
import com.wineff.akonmoney.ffi.LifestyleInflationOut
import com.wineff.akonmoney.ffi.StepsInflationOut
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeParseException

object IncomeStepsCodec {
    private const val FROM = "from"
    private const val AMOUNT_MINOR = "amountMinor"

    fun encode(steps: List<IncomeStep>): String = JsonArray(
        normalized(steps).map { step ->
            JsonObject(
                mapOf(FROM to JsonPrimitive(step.from.toString()), AMOUNT_MINOR to JsonPrimitive(step.amountMinor)),
            )
        },
    ).toString()

    fun decode(raw: String?): IncomeSteps {
        if (raw == null) return IncomeSteps()
        val array = runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonArray
        val steps = array?.mapNotNull { (it as? JsonObject)?.let(::stepOf) }.orEmpty()
        return IncomeSteps(normalized(steps), saved = true)
    }

    private fun stepOf(entry: JsonObject): IncomeStep? {
        val from = (entry[FROM] as? JsonPrimitive)?.takeIf { it.isString }?.content?.let(::monthOrNull)
        val amount = (entry[AMOUNT_MINOR] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        return if (from == null || amount == null) null else IncomeStep(from, amount)
    }

    private fun normalized(steps: List<IncomeStep>): List<IncomeStep> = steps
        .filter { it.amountMinor > 0 }
        .associateBy { it.from }
        .values
        .sortedBy { it.from }
}

internal fun monthOrNull(text: String): YearMonth? = try {
    YearMonth.parse(text)
} catch (_: DateTimeParseException) {
    null
}

internal class IncomeRepositoryImpl(private val runner: CoreRunner) : IncomeRepository {
    override fun incomeSteps(): Flow<IncomeSteps> = runner.observe { savedSteps() }

    override suspend fun setIncomeSteps(steps: List<IncomeStep>) {
        runner.write { store.putAppState(PreferenceKeys.INCOME_STEPS, IncomeStepsCodec.encode(steps)) }
    }

    override fun lifestyleInflation(asOf: LocalDate): Flow<LifestyleInflation> = runner.observe {
        val inputs = savedSteps().steps.map { IncomeStepInput(it.from.toString(), it.amountMinor) }
        store.lifestyleInflationSteps(inputs, asOf.toString(), zoneMinutes()).toDomain()
    }

    private fun CoreSession.savedSteps(): IncomeSteps =
        IncomeStepsCodec.decode(appStateValues()[PreferenceKeys.INCOME_STEPS])
}

private fun LifestyleInflationOut.toDomain(): LifestyleInflation = when (this) {
    LifestyleInflationOut.NeedsIncome -> LifestyleInflation.NeedsIncome

    is LifestyleInflationOut.NotEnoughData ->
        monthOrNull(changeMonth)?.let {
            LifestyleInflation.NotEnoughData(it, beforeMonths.toInt(), afterMonths.toInt(), monthsMissing.toInt())
        } ?: LifestyleInflation.NeedsIncome

    is LifestyleInflationOut.Ready -> report.toDomain()?.let(LifestyleInflation::Ready)
        ?: LifestyleInflation.NeedsIncome
}

private fun StepsInflationOut.toDomain(): InflationReport? {
    val change = monthOrNull(changeMonth) ?: return null
    return InflationReport(
        changeMonth = change,
        beforeMonths = beforeMonths.toInt(),
        afterMonths = afterMonths.toInt(),
        beforeAvgMinor = beforeAvgMinor,
        afterAvgMinor = afterAvgMinor,
        incomeBeforeMinor = incomeBeforeMinor,
        incomeAfterMinor = incomeAfterMinor,
        spendingMultiplier = spendingMultiplier,
        incomeMultiplier = incomeMultiplier,
        inflationRatio = inflationRatio,
        tier = tier.toDomain(),
        extraSpendingPerMonthMinor = extraSpendingPerMonthMinor,
        raisePerMonthMinor = raisePerMonthMinor,
        shareOfRaise = shareOfRaise,
        months = months.mapNotNull { month -> monthOrNull(month.month)?.let { MonthSpending(it, month.spentMinor) } },
        changeIndex = changeIndex.toInt(),
    )
}

private fun InflationTierOut.toDomain(): InflationTier = when (this) {
    InflationTierOut.EXCELLENT -> InflationTier.Excellent
    InflationTierOut.GOOD -> InflationTier.Good
    InflationTierOut.MODERATE -> InflationTier.Moderate
    InflationTierOut.HIGH_CREEP -> InflationTier.HighCreep
    InflationTierOut.OVERSHOOT -> InflationTier.Overshoot
}
