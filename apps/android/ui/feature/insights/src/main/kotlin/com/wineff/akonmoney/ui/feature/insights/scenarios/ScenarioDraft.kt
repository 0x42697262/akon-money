package com.wineff.akonmoney.ui.feature.insights.scenarios

import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind

internal data class MergeResult(val rules: List<ScenarioRule>, val added: Int, val kept: Int)

internal object SheetKinds {
    const val NEW = "new"
    const val SUGGEST = "suggest"
    const val SOLVE = "solve"
    const val TAG = "tag"
    const val NAME = "name"
    const val ADJUST = "adjust"
}

internal fun ScenarioRule.toDraft(): DraftRule = DraftRule(tag, kind.name, value)

internal fun DraftRule.toRule(): ScenarioRule? =
    ScenarioRuleKind.entries.firstOrNull { it.name == kind }?.let { ScenarioRule(tag, it, value) }

internal fun List<ScenarioRule>.toDraftRules(): ArrayList<DraftRule> = mapTo(ArrayList()) { it.toDraft() }

internal fun List<DraftRule>.toRules(): List<ScenarioRule> = mapNotNull { it.toRule() }

internal fun SavedScenarioDraft.toSaved(): SavedScenario = SavedScenario(name, rules.toRules())

internal fun draftOf(name: String, rules: List<ScenarioRule>, saved: Boolean, fresh: Boolean): SavedScenarioDraft {
    val current = rules.toDraftRules()
    return SavedScenarioDraft(
        name = name,
        rules = current,
        baselineName = name,
        baselineRules = if (fresh) ArrayList() else ArrayList(current),
        savedName = name.takeIf { saved },
    )
}

internal fun changedTags(rules: List<ScenarioRule>): List<String> = rules.map { it.tag }.distinct()

internal fun withRule(rules: List<ScenarioRule>, rule: ScenarioRule): List<ScenarioRule> {
    val first = rules.indexOfFirst { it.tag == rule.tag }
    if (first < 0) return rules + rule
    return rules.filterIndexed { index, existing -> index == first || existing.tag != rule.tag }
        .map { if (it.tag == rule.tag) rule else it }
}

internal fun withoutTag(rules: List<ScenarioRule>, tag: String): List<ScenarioRule> = rules.filterNot { it.tag == tag }

internal fun merged(rules: List<ScenarioRule>, add: List<ScenarioRule>): MergeResult {
    val mine = rules.mapTo(HashSet()) { it.tag }
    val fresh = add.filterNot { it.tag in mine }
    val addedTags = fresh.map { it.tag }.distinct().size
    val keptTags = add.map { it.tag }.distinct().count { it in mine }
    return MergeResult(rules + fresh, addedTags, keptTags)
}

internal fun savedWith(saved: List<SavedScenario>, entry: SavedScenario, replacing: String?): List<SavedScenario> {
    val anchor = saved.indexOfFirst { it.name == replacing }.takeIf { it >= 0 }
        ?: saved.indexOfFirst { it.name == entry.name }.takeIf { it >= 0 }
    val kept = saved.filterNot { it.name == replacing || it.name == entry.name }
    if (anchor == null) return kept + entry
    val position = saved.take(anchor).count { it.name != replacing && it.name != entry.name }
    return kept.take(position) + entry + kept.drop(position)
}

internal fun SavedScenarioDraft.renamingTags(renamed: Map<String, String>): SavedScenarioDraft {
    val rename = { rules: List<DraftRule> ->
        rules.mapTo(ArrayList()) { rule ->
            renamed[rule.tag]?.let { rule.copy(tag = it) }
                ?: rule
        }
    }
    return copy(rules = rename(rules), baselineRules = rename(baselineRules))
}

internal fun storedRenames(baseline: List<DraftRule>, stored: List<ScenarioRule>): Map<String, String> {
    val sameShape =
        baseline.size == stored.size &&
            baseline.zip(stored).all { (before, after) ->
                before.kind == after.kind.name && before.value == after.value
            }
    if (!sameShape) return emptyMap()
    val pairs = baseline.zip(stored).filter { (before, after) -> before.tag != after.tag }.map { (before, after) ->
        before.tag to
            after.tag
    }
    val renamed = pairs.toMap()
    return renamed.takeIf { pairs.all { (old, new) -> renamed[old] == new } }.orEmpty()
}
