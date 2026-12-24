package com.wineff.akonmoney.domain.report

import java.time.YearMonth

enum class ScenarioRuleKind { Multiplier, CapMonthly, ZeroMonths }

data class ScenarioRule(val tag: String, val kind: ScenarioRuleKind, val value: Double)

data class SavedScenario(val name: String, val rules: List<ScenarioRule>)

sealed interface ScenarioEdit {
    data class Cut(val percent: Int) : ScenarioEdit

    data class Cap(val monthlyMinor: Long) : ScenarioEdit

    data class Pause(val months: Int) : ScenarioEdit
}

data class ScenarioTag(
    val tagId: Long,
    val name: String,
    val color: String,
    val monthlyMinor: Long,
    val annualMinor: Long,
    val medianMonthlyMinor: Long,
    val priorAnnualMinor: Long,
    val essential: Boolean,
    val flexible: Boolean,
    val capMaxMinor: Long,
    val defaultCapMinor: Long,
)

data class ScenarioBaseline(val exponent: Int, val tags: List<ScenarioTag>, val untaggedMonthlyMinor: Long)

enum class ScenarioPresetCode { TrimTop, CapSpikes, MatchLastYear, PauseTag, BankLarge }

enum class ScenarioPresetBlock { NoFlexibleTags, NoLastYear, AtOrBelowLastYear, NoLargeBuys, SavesNothing }

data class ScenarioPreset(
    val code: ScenarioPresetCode,
    val rules: List<ScenarioRule>,
    val savingsAnnualMinor: Long,
    val tagCount: Int,
    val pausedTag: String?,
    val block: ScenarioPresetBlock?,
)

data class ScenarioRules(
    val windowMonths: Int,
    val trimCount: Int,
    val trimCutPct: Int,
    val pausePresetMonths: Int,
    val pauseMinMonths: Int,
    val pauseMaxMonths: Int,
    val largeFloorMinor: Long,
    val solverMaxCutPct: Int,
    val growthDefaultBp: Int,
    val growthMaxBp: Int,
    val growthStepBp: Int,
    val chartYears: List<Int>,
    val chartYearsDefault: Int,
    val cutStepPct: Int,
    val quickCutsPct: List<Int>,
    val capStepMinor: Long,
    val capSliderPct: Int,
    val defaultCutPct: Int,
    val defaultPauseMonths: Int,
)

data class ScenariosReport(
    val rules: ScenarioRules,
    val baseline: ScenarioBaseline,
    val baselineAnnualMinor: Long,
    val presets: List<ScenarioPreset>,
    val historyCount: Int,
    val window: List<YearMonth>,
)

data class ScenarioChange(
    val kind: ScenarioRuleKind,
    val ruleCount: Int,
    val cutPct: Int,
    val capMonthlyMinor: Long,
    val pauseMonths: Int,
)

data class ScenarioTagImpact(
    val name: String,
    val tagId: Long?,
    val monthlyMinor: Long,
    val scenarioMonthlyMinor: Long,
    val annualMinor: Long,
    val scenarioAnnualMinor: Long,
    val savingsAnnualMinor: Long,
    val change: ScenarioChange?,
    val hasSpending: Boolean,
)

data class GrowthPoint(val year: Int, val valueMinor: Long)

data class ScenarioImpact(
    val baselineAnnualMinor: Long,
    val scenarioAnnualMinor: Long,
    val savingsAnnualMinor: Long,
    val savingsMonthlyMinor: Long,
    val savingsSharePct: Double,
    val tags: List<ScenarioTagImpact>,
    val growth: List<GrowthPoint>,
)

data class ScenarioProposal(val rules: List<ScenarioRule>, val targetMinor: Long, val achievedMinor: Long)

data class GoalTimeline(val baselineMonths: Long, val scenarioMonths: Long)
