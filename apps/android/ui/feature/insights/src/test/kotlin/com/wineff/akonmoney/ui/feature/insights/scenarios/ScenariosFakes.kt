package com.wineff.akonmoney.ui.feature.insights.scenarios

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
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
import com.wineff.akonmoney.ui.feature.insights.FailureSwitch
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import java.time.YearMonth
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToLong

private const val MONTHS = 12L
private const val CENTS = 100.0
private const val PERCENT = 100.0
private const val BASIS_POINTS = 10_000.0

val SCENARIO_RULES =
    ScenarioRules(
        windowMonths = 6,
        trimCount = 3,
        trimCutPct = 50,
        pausePresetMonths = 3,
        pauseMinMonths = 1,
        pauseMaxMonths = 12,
        largeFloorMinor = 200_000L,
        solverMaxCutPct = 50,
        growthDefaultBp = 600,
        growthMaxBp = 1_200,
        growthStepBp = 50,
        chartYears = listOf(5, 10, 20),
        chartYearsDefault = 10,
        cutStepPct = 5,
        quickCutsPct = listOf(10, 25, 50, 100),
        capStepMinor = 10_000L,
        capSliderPct = 120,
        defaultCutPct = 25,
        defaultPauseMonths = 2,
    )

fun scenarioTag(id: Long, name: String, monthly: Long, color: String, essential: Boolean = false): ScenarioTag =
    ScenarioTag(
        tagId = id,
        name = name,
        color = color,
        monthlyMinor = monthly,
        annualMinor = monthly * MONTHS,
        medianMonthlyMinor = monthly,
        priorAnnualMinor = 0L,
        essential = essential,
        flexible = !essential,
        capMaxMinor = ((monthly * 12 / 10 + 9_999) / 10_000).coerceAtLeast(1) * 10_000,
        defaultCapMinor = (monthly * 3 / 4 + 5_000) / 10_000 * 10_000,
    )

val RENT_TAG = scenarioTag(10, "Rent", 1_200_000L, "#30B0C7", essential = true)
val GROCERY_TAG = scenarioTag(2, "Grocery", 937_500L, "#FF9500")
val EATING_OUT_TAG = scenarioTag(3, "Eating Out", 200_200L, "#FF9500")
val COFFEE_TAG = scenarioTag(102, "Coffee", 151_700L, "#A2845E")
val GADGETS_TAG = scenarioTag(6, "Gadgets", 166_100L, "#AF52DE")

private val FIXTURE_CATEGORIES =
    mapOf("Rent" to "Bills", "Grocery" to "Food", "Eating Out" to "Food", "Coffee" to "Food", "Gadgets" to "Shopping")

val SCENARIO_TAGS =
    listOf(RENT_TAG, GROCERY_TAG, EATING_OUT_TAG, COFFEE_TAG, GADGETS_TAG).map {
        Tag(it.tagId, it.name, it.color, FIXTURE_CATEGORIES.getValue(it.name), isTransfer = false)
    }

val SAMPLE_BASELINE =
    ScenarioBaseline(2, listOf(RENT_TAG, GROCERY_TAG, EATING_OUT_TAG, GADGETS_TAG, COFFEE_TAG), 3_200L)

val SAMPLE_SCENARIOS =
    ScenariosReport(
        rules = SCENARIO_RULES,
        baseline = SAMPLE_BASELINE,
        baselineAnnualMinor = SAMPLE_BASELINE.tags.sumOf { it.annualMinor } + 3_200L * MONTHS,
        presets =
        listOf(
            ScenarioPreset(
                ScenarioPresetCode.TrimTop,
                listOf(EATING_OUT_TAG, GADGETS_TAG, COFFEE_TAG).map {
                    ScenarioRule(it.name, ScenarioRuleKind.Multiplier, 0.5)
                },
                3_108_000L,
                3,
                null,
                null,
            ),
            ScenarioPreset(ScenarioPresetCode.CapSpikes, emptyList(), 0L, 0, null, ScenarioPresetBlock.SavesNothing),
            ScenarioPreset(ScenarioPresetCode.MatchLastYear, emptyList(), 0L, 0, null, ScenarioPresetBlock.NoLastYear),
            ScenarioPreset(
                ScenarioPresetCode.PauseTag,
                listOf(ScenarioRule("Eating Out", ScenarioRuleKind.ZeroMonths, 3.0)),
                600_600L,
                1,
                "Eating Out",
                null,
            ),
            ScenarioPreset(ScenarioPresetCode.BankLarge, emptyList(), 0L, 0, null, ScenarioPresetBlock.NoLargeBuys),
        ),
        historyCount = 2_104,
        window = (5..10).map { YearMonth.of(2026, it) },
    )

val EMPTY_SCENARIOS = SAMPLE_SCENARIOS.copy(
    baseline = ScenarioBaseline(2, emptyList(), 0L),
    baselineAnnualMinor = 0L,
    historyCount = 0,
)

class FakeScenariosRepository(report: ScenariosReport = SAMPLE_SCENARIOS, saved: List<SavedScenario> = emptyList()) :
    ScenariosRepository {
    val reports = MutableStateFlow(report)
    val stored = MutableStateFlow(saved)
    val replaced = mutableListOf<List<SavedScenario>>()
    val failure = FailureSwitch(failing = false)
    var unreadable = false
    var silent = false
    val ruleDelays = ArrayDeque<Long>()
    var saveDelay = 0L
    var reportCalls = 0
    val applied = mutableListOf<Pair<Int, Int>>()

    override fun report(): Flow<ScenariosReport> {
        reportCalls += 1
        if (silent) return flow { awaitCancellation() }
        return failure.guard(reports)
    }

    override fun saved(): Flow<List<SavedScenario>> = flow {
        if (unreadable) throw DomainError.Validation(ErrorCode.SavedScenariosUnreadable, "unreadable")
        stored.collect { emit(it) }
    }

    override suspend fun replaceSaved(scenarios: List<SavedScenario>) {
        if (unreadable) throw DomainError.Validation(ErrorCode.SavedScenariosUnreadable, "unreadable")
        delay(saveDelay)
        replaced += scenarios
        stored.value = scenarios
    }

    override suspend fun apply(
        baseline: ScenarioBaseline,
        rules: List<ScenarioRule>,
        growthBasisPoints: Int,
        years: Int,
    ): ScenarioImpact {
        applied += growthBasisPoints to years
        val names =
            baseline.tags.map { it.name } +
                rules.map { it.tag }.filter { name -> baseline.tags.none { it.name == name } }.distinct()
        val tags = names.map { name ->
            impactOf(
                baseline.tags.firstOrNull { it.name == name },
                name,
                rules.filter {
                    it.tag ==
                        name
                },
            )
        }
        val untagged = baseline.untaggedMonthlyMinor * MONTHS
        val base = tags.sumOf { it.annualMinor } + untagged
        val scenario = tags.sumOf { it.scenarioAnnualMinor } + untagged
        val savings = (base - scenario).coerceAtLeast(0L)
        return ScenarioImpact(
            baselineAnnualMinor = base,
            scenarioAnnualMinor = scenario,
            savingsAnnualMinor = savings,
            savingsMonthlyMinor = (savings / MONTHS.toDouble()).roundToLong(),
            savingsSharePct = if (base > 0) savings * PERCENT / base else 0.0,
            tags = tags,
            growth = (0..years).map { GrowthPoint(it, grown(savings, it, growthBasisPoints)) },
        )
    }

    private fun grown(annual: Long, years: Int, basisPoints: Int): Long {
        val rate = basisPoints / BASIS_POINTS
        return if (rate <= 0.0) annual * years else (annual * ((1 + rate).pow(years) - 1) / rate).roundToLong()
    }

    private fun impactOf(tag: ScenarioTag?, name: String, rules: List<ScenarioRule>): ScenarioTagImpact {
        val monthly = tag?.monthlyMinor ?: 0L
        val annual = monthly * MONTHS
        var next = annual
        rules.forEach { rule ->
            next =
                when (rule.kind) {
                    ScenarioRuleKind.Multiplier -> (next * rule.value).roundToLong()
                    ScenarioRuleKind.CapMonthly -> minOf(next, (rule.value * CENTS).roundToLong() * MONTHS)
                    ScenarioRuleKind.ZeroMonths -> (monthly * (MONTHS - rule.value)).roundToLong()
                }
        }
        val last = rules.lastOrNull()
        return ScenarioTagImpact(
            name = name,
            tagId = tag?.tagId,
            monthlyMinor = monthly,
            scenarioMonthlyMinor = (next / MONTHS.toDouble()).roundToLong(),
            annualMinor = annual,
            scenarioAnnualMinor = next,
            savingsAnnualMinor = (annual - next).coerceAtLeast(0L),
            change =
            last?.let {
                ScenarioChange(
                    kind = it.kind,
                    ruleCount = rules.size,
                    cutPct = if (it.kind ==
                        ScenarioRuleKind.Multiplier
                    ) {
                        ((1 - it.value) * PERCENT).roundToLong().toInt()
                    } else {
                        0
                    },
                    capMonthlyMinor = if (it.kind ==
                        ScenarioRuleKind.CapMonthly
                    ) {
                        (it.value * CENTS).roundToLong()
                    } else {
                        0L
                    },
                    pauseMonths = if (it.kind == ScenarioRuleKind.ZeroMonths) it.value.toInt() else 0,
                )
            },
            hasSpending = monthly > 0,
        )
    }

    override suspend fun solve(baseline: ScenarioBaseline, targetMinor: Long, leaveBills: Boolean): ScenarioProposal {
        var remaining = targetMinor
        val rules = mutableListOf<ScenarioRule>()
        baseline.tags.filter { !(leaveBills && it.essential) }.forEach { tag ->
            if (remaining <= 0) return@forEach
            val saving = minOf(remaining, tag.annualMinor / 2)
            rules +=
                ScenarioRule(tag.name, ScenarioRuleKind.Multiplier, maxOf(0.5, 1 - saving.toDouble() / tag.annualMinor))
            remaining -= saving
        }
        return ScenarioProposal(rules, targetMinor, targetMinor - remaining.coerceAtLeast(0L))
    }

    override suspend fun goal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): GoalTimeline? {
        if (goalMinor <= 0 || setAsideMinor <= 0) return null
        val monthly = setAsideMinor + savingsAnnualMinor / MONTHS.toDouble()
        return GoalTimeline(ceil(goalMinor.toDouble() / setAsideMinor).toLong(), ceil(goalMinor / monthly).toLong())
    }

    override suspend fun rule(tag: String, edit: ScenarioEdit, exponent: Int): ScenarioRule {
        delay(ruleDelays.removeFirstOrNull() ?: 0L)
        return ruleOf(tag, edit)
    }

    override suspend fun limit(text: String, currencyCode: String): Long =
        text.trim().replace(",", "").toLongOrNull()?.takeIf { it >= 0 }?.let { it * CENTS.toLong() }
            ?: throw DomainError.Validation(
                if (text.trim().startsWith("-")) ErrorCode.AmountNotPositive else ErrorCode.AmountInvalid,
                "refused",
            )

    override suspend fun rules(): ScenarioRules = SCENARIO_RULES

    private fun ruleOf(tag: String, edit: ScenarioEdit): ScenarioRule = when (edit) {
        is ScenarioEdit.Cut -> ScenarioRule(tag, ScenarioRuleKind.Multiplier, (PERCENT - edit.percent) / PERCENT)
        is ScenarioEdit.Cap -> ScenarioRule(tag, ScenarioRuleKind.CapMonthly, edit.monthlyMinor / CENTS)
        is ScenarioEdit.Pause -> ScenarioRule(tag, ScenarioRuleKind.ZeroMonths, edit.months.toDouble())
    }
}
