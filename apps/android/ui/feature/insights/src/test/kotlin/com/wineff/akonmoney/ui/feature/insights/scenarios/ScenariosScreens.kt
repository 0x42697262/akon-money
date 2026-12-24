package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.runtime.Composable
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.feature.insights.momentum.SheetFrame
import kotlinx.coroutines.runBlocking

val SCENARIO_PESO = CurrencyFormat("₱", 2)
val EAT_IN_MORE =
    listOf(
        ScenarioRule("Eating Out", ScenarioRuleKind.Multiplier, 0.5),
        ScenarioRule("Grocery", ScenarioRuleKind.CapMonthly, 7_000.0),
    )
val SAVED_SAMPLES =
    listOf(
        SavedScenario("Less eating out", listOf(ScenarioRule("Eating Out", ScenarioRuleKind.Multiplier, 0.5))),
        SavedScenario(
            "Big squeeze for the trip",
            listOf("Eating Out", "Gadgets", "Coffee", "Grocery", "Rent").map {
                ScenarioRule(it, ScenarioRuleKind.Multiplier, 0.8)
            },
        ),
    )

private val scenarioTags = ScenarioTags(SCENARIO_TAGS)

fun scenarioImpact(rules: List<ScenarioRule>, years: Int = 10): ScenarioImpact =
    runBlocking { FakeScenariosRepository().apply(SAMPLE_BASELINE, rules, 600, years) }

fun homeState(saved: List<SavedScenario> = SAVED_SAMPLES, unreadable: Boolean = false): ScenariosState {
    val load = if (unreadable) SavedLoad.Unreadable(ErrorCode.SavedScenariosUnreadable) else SavedLoad.Ready(saved)
    val savings = saved.map { scenarioImpact(it.rules, 0).savingsAnnualMinor }
    return ScenariosState(
        load = LoadState.Content,
        page = ScenariosPage.Home,
        home = homeUi(SAMPLE_SCENARIOS, load, savings, scenarioTags, SCENARIO_PESO),
    )
}

fun draftFor(rules: List<ScenarioRule>, name: String = "Eat in more", dirty: Boolean = true): SavedScenarioDraft =
    draftOf(name, rules, saved = !dirty, fresh = dirty)

fun editorState(
    rules: List<ScenarioRule> = EAT_IN_MORE,
    name: String = "Eat in more",
    sheet: ScenarioSheet? = null,
): ScenariosState {
    val impact = scenarioImpact(rules)
    return ScenariosState(
        load = LoadState.Content,
        page = ScenariosPage.Editor,
        editor = editorUi(draftFor(rules, name), rules, impact, scenarioTags, SCENARIO_PESO),
        sheet = sheet,
    )
}

fun tagSheet(rules: List<ScenarioRule>, tag: String, capText: String = ""): TagSheetUi {
    val impact = scenarioImpact(rules)
    val row = impact.tags.first { it.name == tag }
    val base = SAMPLE_BASELINE.tags.firstOrNull { it.name == tag }
    val own = rules.filter { it.tag == tag }
    val change = row.change
    return TagSheetUi(
        name = tag,
        tag = scenarioTags.of(tag, row.tagId),
        mode = own.singleOrNull()?.kind,
        combined = own.size,
        cutPct = change?.cutPct ?: 0,
        quickCuts = SCENARIO_RULES.quickCutsPct,
        cutStep = SCENARIO_RULES.cutStepPct,
        capText = capText,
        capError = null,
        capMinor = change?.capMonthlyMinor ?: 0L,
        capMaxMinor = base?.capMaxMinor ?: SCENARIO_RULES.capStepMinor,
        capStepMinor = SCENARIO_RULES.capStepMinor,
        capMax = money(base?.capMaxMinor ?: SCENARIO_RULES.capStepMinor, SCENARIO_PESO),
        pauseMonths = change?.pauseMonths ?: 0,
        pauseMin = SCENARIO_RULES.pauseMinMonths,
        pauseMax = SCENARIO_RULES.pauseMaxMonths,
        now = money(row.monthlyMinor, SCENARIO_PESO),
        next = change?.let { money(row.scenarioMonthlyMinor, SCENARIO_PESO) },
        savings = change?.let { money(row.savingsAnnualMinor, SCENARIO_PESO) },
        symbol = "₱",
        noSpending = !row.hasSpending,
    )
}

fun detailsState(rules: List<ScenarioRule> = EAT_IN_MORE, goal: Boolean = true): ScenariosState {
    val impact = scenarioImpact(rules)
    val timeline = if (goal) {
        runBlocking {
            FakeScenariosRepository().goal(20_000_000L, 500_000L, impact.savingsAnnualMinor)
        }
    } else {
        null
    }
    val input =
        DetailsInput(
            goalText = if (goal) "200000" else "",
            setAsideText = if (goal) "5000" else "",
            goalError = null,
            setAsideError = null,
            goal = timeline ?: if (goal) GoalTimeline(40, 30) else null,
            growthBp = 600,
            years = 10,
        )
    return ScenariosState(
        load = LoadState.Content,
        page = ScenariosPage.Details,
        details = detailsUi("Eat in more", impact, scenarioTags, SCENARIO_PESO, input),
    )
}

fun presetSamples(): List<PresetUi> = presetsUi(SAMPLE_SCENARIOS, SCENARIO_PESO)

fun solverSample(text: String = "50000", leaveBills: Boolean = true): SolverUi {
    val proposal = runBlocking { FakeScenariosRepository().solve(SAMPLE_BASELINE, text.toLong() * 100, leaveBills) }
    val impact = scenarioImpact(proposal.rules, 0)
    return solverUi(
        SolverResult(text, proposal, impact, null),
        text,
        leaveBills,
        SCENARIO_RULES,
        scenarioTags,
        SCENARIO_PESO,
    )
}

@Composable
fun ScenarioSheetFrame(content: @Composable () -> Unit) = SheetFrame { SheetBody(content) }
