package com.wineff.akonmoney.data.scenarios

import com.wineff.akonmoney.data.DataConstants
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.GrowthPoint
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioBaseline
import com.wineff.akonmoney.domain.report.ScenarioChange
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioPreset
import com.wineff.akonmoney.domain.report.ScenarioPresetBlock
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioProposal
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.report.ScenarioTag
import com.wineff.akonmoney.domain.report.ScenarioTagImpact
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.ffi.SavedWhatIfRecord
import com.wineff.akonmoney.ffi.WhatIfBaselineRecord
import com.wineff.akonmoney.ffi.WhatIfChangeOut
import com.wineff.akonmoney.ffi.WhatIfEditInput
import com.wineff.akonmoney.ffi.WhatIfImpactOut
import com.wineff.akonmoney.ffi.WhatIfPresetBlock
import com.wineff.akonmoney.ffi.WhatIfPresetCode
import com.wineff.akonmoney.ffi.WhatIfPresetOut
import com.wineff.akonmoney.ffi.WhatIfReportOut
import com.wineff.akonmoney.ffi.WhatIfRuleKind
import com.wineff.akonmoney.ffi.WhatIfRuleRecord
import com.wineff.akonmoney.ffi.WhatIfRulesOut
import com.wineff.akonmoney.ffi.WhatIfTagImpactOut
import com.wineff.akonmoney.ffi.WhatIfTagRecord
import kotlinx.coroutines.flow.Flow
import java.time.YearMonth

internal class ScenariosRepositoryImpl(private val runner: CoreRunner) : ScenariosRepository {
    override fun report(): Flow<ScenariosReport> = runner.observe { scenariosReport(store.whatIfs(zoneId())) }

    override fun saved(): Flow<List<SavedScenario>> = runner.observe { store.savedWhatIfs().map { it.toDomain() } }

    override suspend fun replaceSaved(scenarios: List<SavedScenario>) = runner.write {
        store.replaceSavedWhatIfs(scenarios.map { it.toRecord() })
    }

    override suspend fun apply(
        baseline: ScenarioBaseline,
        rules: List<ScenarioRule>,
        growthBasisPoints: Int,
        years: Int,
    ): ScenarioImpact = runner.call {
        core.whatIfApply(baseline.toRecord(), rules.map { it.toRecord() }, growthBasisPoints, years).toDomain()
    }

    override suspend fun solve(baseline: ScenarioBaseline, targetMinor: Long, leaveBills: Boolean): ScenarioProposal =
        runner.call {
            val out = core.whatIfSolve(baseline.toRecord(), targetMinor, leaveBills)
            ScenarioProposal(out.rules.map { it.toDomain() }, out.targetMinor, out.achievedMinor)
        }

    override suspend fun goal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): GoalTimeline? =
        runner.call {
            core.whatIfGoal(goalMinor, setAsideMinor, savingsAnnualMinor)?.let {
                GoalTimeline(it.baselineMonths, it.scenarioMonths)
            }
        }

    override suspend fun rule(tag: String, edit: ScenarioEdit, exponent: Int): ScenarioRule = runner.call {
        core.whatIfRule(tag, edit.toInput(), exponent).toDomain()
    }

    override suspend fun limit(text: String, currencyCode: String): Long = runner.call {
        core.evaluateLimit(text, currencyCode)
    }

    override suspend fun rules(): ScenarioRules = runner.call {
        core.whatIfRules(DataConstants.FALLBACK_EXPONENT).toDomain()
    }
}

internal fun scenariosReport(out: WhatIfReportOut): ScenariosReport = ScenariosReport(
    rules = out.rules.toDomain(),
    baseline = out.baseline.toDomain(),
    baselineAnnualMinor = out.baselineAnnualMinor,
    presets = out.presets.map { it.toDomain() },
    historyCount = out.historyCount.toInt(),
    window = out.window.map(YearMonth::parse),
)

private fun WhatIfRulesOut.toDomain(): ScenarioRules = ScenarioRules(
    windowMonths = windowMonths.toInt(),
    trimCount = trimCount.toInt(),
    trimCutPct = trimCutPct.toInt(),
    pausePresetMonths = pausePresetMonths.toInt(),
    pauseMinMonths = pauseMinMonths.toInt(),
    pauseMaxMonths = pauseMaxMonths.toInt(),
    largeFloorMinor = largeFloorMinor,
    solverMaxCutPct = solverMaxCutPct.toInt(),
    growthDefaultBp = growthDefaultBp.toInt(),
    growthMaxBp = growthMaxBp.toInt(),
    growthStepBp = growthStepBp.toInt(),
    chartYears = chartYears.map { it.toInt() },
    chartYearsDefault = chartYearsDefault.toInt(),
    cutStepPct = cutStepPct.toInt(),
    quickCutsPct = quickCutsPct.map { it.toInt() },
    capStepMinor = capStepMinor,
    capSliderPct = capSliderPct.toInt(),
    defaultCutPct = defaultCutPct.toInt(),
    defaultPauseMonths = defaultPauseMonths.toInt(),
)

private fun WhatIfBaselineRecord.toDomain(): ScenarioBaseline =
    ScenarioBaseline(exponent.toInt(), tags.map { it.toDomain() }, untaggedMonthlyMinor)

private fun ScenarioBaseline.toRecord(): WhatIfBaselineRecord =
    WhatIfBaselineRecord(exponent.toUInt(), tags.map { it.toRecord() }, untaggedMonthlyMinor)

private fun WhatIfTagRecord.toDomain(): ScenarioTag = ScenarioTag(
    tagId = tagId,
    name = name,
    color = color,
    monthlyMinor = monthlyMinor,
    annualMinor = annualMinor,
    medianMonthlyMinor = medianMonthlyMinor,
    priorAnnualMinor = priorAnnualMinor,
    essential = essential,
    flexible = flexible,
    capMaxMinor = capMaxMinor,
    defaultCapMinor = defaultCapMinor,
)

private fun ScenarioTag.toRecord(): WhatIfTagRecord = WhatIfTagRecord(
    tagId = tagId,
    name = name,
    color = color,
    monthlyMinor = monthlyMinor,
    annualMinor = annualMinor,
    medianMonthlyMinor = medianMonthlyMinor,
    priorAnnualMinor = priorAnnualMinor,
    essential = essential,
    flexible = flexible,
    capMaxMinor = capMaxMinor,
    defaultCapMinor = defaultCapMinor,
)

private fun WhatIfPresetOut.toDomain(): ScenarioPreset = ScenarioPreset(
    code = code.toDomain(),
    rules = rules.map { it.toDomain() },
    savingsAnnualMinor = savingsAnnualMinor,
    tagCount = tagCount.toInt(),
    pausedTag = pausedTag,
    block = block?.toDomain(),
)

private fun WhatIfPresetCode.toDomain(): ScenarioPresetCode = when (this) {
    WhatIfPresetCode.TRIM_TOP -> ScenarioPresetCode.TrimTop
    WhatIfPresetCode.CAP_SPIKES -> ScenarioPresetCode.CapSpikes
    WhatIfPresetCode.MATCH_LAST_YEAR -> ScenarioPresetCode.MatchLastYear
    WhatIfPresetCode.PAUSE_TAG -> ScenarioPresetCode.PauseTag
    WhatIfPresetCode.BANK_LARGE -> ScenarioPresetCode.BankLarge
}

private fun WhatIfPresetBlock.toDomain(): ScenarioPresetBlock = when (this) {
    WhatIfPresetBlock.NO_FLEXIBLE_TAGS -> ScenarioPresetBlock.NoFlexibleTags
    WhatIfPresetBlock.NO_LAST_YEAR -> ScenarioPresetBlock.NoLastYear
    WhatIfPresetBlock.AT_OR_BELOW_LAST_YEAR -> ScenarioPresetBlock.AtOrBelowLastYear
    WhatIfPresetBlock.NO_LARGE_BUYS -> ScenarioPresetBlock.NoLargeBuys
    WhatIfPresetBlock.SAVES_NOTHING -> ScenarioPresetBlock.SavesNothing
}

private fun WhatIfRuleKind.toDomain(): ScenarioRuleKind = when (this) {
    WhatIfRuleKind.MULTIPLIER -> ScenarioRuleKind.Multiplier
    WhatIfRuleKind.CAP_MONTHLY -> ScenarioRuleKind.CapMonthly
    WhatIfRuleKind.ZERO_MONTHS -> ScenarioRuleKind.ZeroMonths
}

private fun ScenarioRuleKind.toRecord(): WhatIfRuleKind = when (this) {
    ScenarioRuleKind.Multiplier -> WhatIfRuleKind.MULTIPLIER
    ScenarioRuleKind.CapMonthly -> WhatIfRuleKind.CAP_MONTHLY
    ScenarioRuleKind.ZeroMonths -> WhatIfRuleKind.ZERO_MONTHS
}

private fun WhatIfRuleRecord.toDomain(): ScenarioRule = ScenarioRule(tag, kind.toDomain(), value)

private fun ScenarioRule.toRecord(): WhatIfRuleRecord = WhatIfRuleRecord(tag, kind.toRecord(), value)

private fun SavedWhatIfRecord.toDomain(): SavedScenario = SavedScenario(name, rules.map { it.toDomain() })

private fun SavedScenario.toRecord(): SavedWhatIfRecord = SavedWhatIfRecord(name, rules.map { it.toRecord() })

private fun ScenarioEdit.toInput(): WhatIfEditInput = when (this) {
    is ScenarioEdit.Cut -> WhatIfEditInput.Cut(percent.coerceAtLeast(0).toUInt())
    is ScenarioEdit.Cap -> WhatIfEditInput.Cap(monthlyMinor)
    is ScenarioEdit.Pause -> WhatIfEditInput.Pause(months.coerceAtLeast(0).toUInt())
}

internal fun WhatIfImpactOut.toDomain(): ScenarioImpact = ScenarioImpact(
    baselineAnnualMinor = baselineAnnualMinor,
    scenarioAnnualMinor = scenarioAnnualMinor,
    savingsAnnualMinor = savingsAnnualMinor,
    savingsMonthlyMinor = savingsMonthlyMinor,
    savingsSharePct = savingsSharePct,
    tags = tags.map { it.toDomain() },
    growth = growth.map { GrowthPoint(it.year.toInt(), it.valueMinor) },
)

private fun WhatIfTagImpactOut.toDomain(): ScenarioTagImpact = ScenarioTagImpact(
    name = name,
    tagId = tagId,
    monthlyMinor = monthlyMinor,
    scenarioMonthlyMinor = scenarioMonthlyMinor,
    annualMinor = annualMinor,
    scenarioAnnualMinor = scenarioAnnualMinor,
    savingsAnnualMinor = savingsAnnualMinor,
    change = change?.toDomain(),
    hasSpending = hasSpending,
)

private fun WhatIfChangeOut.toDomain(): ScenarioChange =
    ScenarioChange(kind.toDomain(), ruleCount.toInt(), cutPct.toInt(), capMonthlyMinor, pauseMonths.toInt())
