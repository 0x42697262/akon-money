package com.wineff.akonmoney.ui.feature.insights.scenarios

import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.ScenarioChange
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioProposal
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.report.ScenarioTagImpact
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.formatPercentPoints

internal fun money(minor: Long, format: CurrencyFormat): String = formatMoney(minor, format, FractionMode.Never)

internal fun ratePercent(basisPoints: Int): String =
    formatPercentPoints(basisPoints / ScenariosConstants.BASIS_POINTS_PER_PERCENT, ScenariosConstants.RATE_DECIMALS)

fun scenariosEmpty(report: ScenariosReport): ScenariosEmpty? = when {
    report.historyCount == 0 -> ScenariosEmpty.NoSpending
    report.baseline.tags.isEmpty() -> ScenariosEmpty.NoCompleteMonth
    else -> null
}

fun scenariosSummary(report: ScenariosReport, format: CurrencyFormat): ScenariosSummary =
    when (scenariosEmpty(report)) {
        ScenariosEmpty.NoSpending -> ScenariosSummary.NoSpending
        ScenariosEmpty.NoCompleteMonth -> ScenariosSummary.NoCompleteMonth
        null -> ScenariosSummary.Ready(money(report.baselineAnnualMinor, format))
    }

internal fun changeWords(change: ScenarioChange, format: CurrencyFormat): ChangeWords = when {
    change.ruleCount > 1 -> ChangeWords.Combined(change.ruleCount)
    change.kind == ScenarioRuleKind.CapMonthly -> ChangeWords.AtMost(money(change.capMonthlyMinor, format))
    change.kind == ScenarioRuleKind.ZeroMonths -> ChangeWords.Paused(change.pauseMonths)
    else -> cutWords(change.cutPct)
}

internal fun cutWords(cutPct: Int): ChangeWords = when {
    cutPct >= ScenariosConstants.WHOLE_PERCENT -> ChangeWords.NoneAtAll
    cutPct == ScenariosConstants.HALF_PERCENT -> ChangeWords.Half
    cutPct == 0 -> ChangeWords.NoChange
    cutPct < 0 -> ChangeWords.More(-cutPct)
    else -> ChangeWords.Less(cutPct)
}

internal class ScenarioTags(tags: List<Tag>) {
    private val byId = tags.associateBy { it.id }
    private val byName = tags.associateBy { it.name }

    fun of(name: String, tagId: Long?): Tag = tagId?.let(byId::get) ?: byName[name]
        ?: Tag(ScenariosConstants.FALLBACK_TAG_ID, name, ScenariosConstants.UNTAGGED_COLOR, "", isTransfer = false)
}

private fun maxMonthly(impact: ScenarioImpact): Long =
    impact.tags.maxOfOrNull { it.monthlyMinor }?.coerceAtLeast(1L) ?: 1L

private fun tagRow(row: ScenarioTagImpact, max: Long, tags: ScenarioTags, format: CurrencyFormat): TagRowUi {
    val change = row.change
    return TagRowUi(
        name = row.name,
        tag = tags.of(row.name, row.tagId),
        now = money(row.monthlyMinor, format),
        next = change?.takeIf { row.hasSpending }?.let { money(row.scenarioMonthlyMinor, format) },
        nowFraction = row.monthlyMinor.toFloat() / max,
        nextFraction = (if (change == null) row.monthlyMinor else row.scenarioMonthlyMinor).toFloat() / max,
        words = change?.let { changeWords(it, format) },
        savings = change?.takeIf { row.hasSpending }?.let { money(row.savingsAnnualMinor, format) },
        noSpending = change != null && !row.hasSpending,
    )
}

internal fun editorUi(
    draft: SavedScenarioDraft,
    rules: List<ScenarioRule>,
    impact: ScenarioImpact,
    tags: ScenarioTags,
    format: CurrencyFormat,
): EditorUi {
    val max = maxMonthly(impact)
    val byName = impact.tags.associateBy { it.name }
    val order = changedTags(rules)
    val changed = order.mapNotNull { name -> byName[name]?.let { tagRow(it, max, tags, format) } }
    val others = impact.tags.filter { it.name !in order && it.hasSpending }.map { tagRow(it, max, tags, format) }
    val baseline = impact.baselineAnnualMinor
    return EditorUi(
        name = draft.name,
        dirty = draft.dirty,
        hasChanges = rules.isNotEmpty(),
        savingsYearMinor = impact.savingsAnnualMinor,
        savingsMonthMinor = impact.savingsMonthlyMinor,
        scenarioYearMinor = impact.scenarioAnnualMinor,
        baselineYear = money(baseline, format),
        whatIfFraction = if (baseline > 0) impact.scenarioAnnualMinor.toFloat() / baseline else 1f,
        format = format,
        changed = changed,
        others = others,
    )
}

internal class DetailsInput(
    val goalText: String,
    val setAsideText: String,
    val goalError: ErrorCode?,
    val setAsideError: ErrorCode?,
    val goal: GoalTimeline?,
    val growthBp: Int,
    val years: Int,
)

internal fun detailsUi(
    name: String,
    impact: ScenarioImpact,
    tags: ScenarioTags,
    format: CurrencyFormat,
    input: DetailsInput,
): DetailsUi {
    val saving = impact.tags.filter { it.savingsAnnualMinor > 0 }.sortedByDescending { it.savingsAnnualMinor }
    val top = saving.firstOrNull()?.savingsAnnualMinor?.coerceAtLeast(1L) ?: 1L
    val growthTop = impact.growth.maxOfOrNull { it.valueMinor }?.coerceAtLeast(1L) ?: 1L
    return DetailsUi(
        name = name,
        savingsYear = money(impact.savingsAnnualMinor, format),
        savingsMonth = money(impact.savingsMonthlyMinor, format),
        spentYear = money(impact.scenarioAnnualMinor, format),
        share = formatPercentPoints(impact.savingsSharePct, ScenariosConstants.SHARE_DECIMALS),
        byTag =
        saving.map {
            SavingRowUi(
                it.name,
                tags.of(it.name, it.tagId),
                money(it.savingsAnnualMinor, format),
                it.savingsAnnualMinor.toFloat() / top,
            )
        },
        growth = impact.growth.map { it.valueMinor.toFloat() / growthTop },
        growthFinal = money(impact.growth.lastOrNull()?.valueMinor ?: 0L, format),
        years = input.years,
        rate = ratePercent(input.growthBp),
        goalText = input.goalText,
        setAsideText = input.setAsideText,
        goalError = input.goalError,
        setAsideError = input.setAsideError,
        goal = input.goal?.let { GoalUi(it.baselineMonths, it.scenarioMonths) },
        symbol = format.symbol,
        growsNothing = impact.savingsAnnualMinor <= 0,
    )
}

internal fun presetsUi(report: ScenariosReport, format: CurrencyFormat): List<PresetUi> = report.presets.map {
    PresetUi(
        code = it.code,
        savings = money(it.savingsAnnualMinor, format),
        tagCount = it.tagCount,
        pausedTag = it.pausedTag,
        block = it.block,
        trimCount = report.rules.trimCount,
        trimCutPct = report.rules.trimCutPct,
        pauseMonths = report.rules.pausePresetMonths,
        largeFloor = money(report.rules.largeFloorMinor, format),
    )
}

internal class SolverResult(
    val text: String,
    val proposal: ScenarioProposal?,
    val impact: ScenarioImpact?,
    val error: ErrorCode?,
)

internal fun solverUi(
    result: SolverResult?,
    text: String,
    leaveBills: Boolean,
    rules: ScenarioRules,
    tags: ScenarioTags,
    format: CurrencyFormat,
): SolverUi {
    val current = result?.takeIf { it.text == text }
    val proposal = current?.proposal
    val byName = current?.impact?.tags.orEmpty().associateBy { it.name }
    val rows = proposal?.rules.orEmpty().mapNotNull { rule ->
        byName[rule.tag]?.let { row ->
            val change = row.change ?: return@let null
            SolverRowUi(
                rule.tag,
                tags.of(rule.tag, row.tagId),
                changeWords(change, format),
                money(row.savingsAnnualMinor, format),
            )
        }
    }
    return SolverUi(
        text = text,
        leaveBills = leaveBills,
        rows = rows,
        target = proposal?.let { money(it.targetMinor, format) },
        achieved = proposal?.let { money(it.achievedMinor, format) },
        short = proposal != null && proposal.achievedMinor < proposal.targetMinor,
        error = current?.error,
        maxCutPct = rules.solverMaxCutPct,
        symbol = format.symbol,
    )
}

internal fun homeUi(
    report: ScenariosReport,
    saved: SavedLoad,
    savings: List<Long>,
    tags: ScenarioTags,
    format: CurrencyFormat,
): HomeUi {
    val entries = (saved as? SavedLoad.Ready)?.scenarios.orEmpty()
    val cards = entries.mapIndexed { index, entry ->
        val names = changedTags(entry.rules)
        val occurrence = entries.take(index).count { it.name == entry.name }
        CardUi(
            name = entry.name,
            savings = money(savings.getOrNull(index) ?: 0L, format),
            tags = names.take(ScenariosConstants.CARD_TAGS).map { tags.of(it, null) },
            more = (names.size - ScenariosConstants.CARD_TAGS).coerceAtLeast(0),
            key = CardKey(entry.name, occurrence),
        )
    }
    return HomeUi(money(report.baselineAnnualMinor, format), cards, (saved as? SavedLoad.Unreadable)?.code)
}
