package com.wineff.akonmoney.ui.feature.insights.scenarios

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import com.wineff.akonmoney.domain.report.ScenarioPresetBlock
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.ui.core.error.errorMessage
import com.wineff.akonmoney.ui.feature.insights.R

@Composable
fun scenariosSummaryText(summary: ScenariosSummary): String = when (summary) {
    ScenariosSummary.Loading -> stringResource(R.string.scenarios_entry_loading)
    ScenariosSummary.NoSpending -> stringResource(R.string.scenarios_entry_empty)
    ScenariosSummary.NoCompleteMonth -> stringResource(R.string.scenarios_entry_month)
    is ScenariosSummary.Ready -> stringResource(R.string.scenarios_entry_ready, summary.yearly)
    is ScenariosSummary.Failed -> errorMessage(summary.code)
}

@Composable
internal fun changeText(words: ChangeWords): String = when (words) {
    is ChangeWords.Less -> stringResource(R.string.scenarios_words_less, words.percent)
    is ChangeWords.More -> stringResource(R.string.scenarios_words_more, words.percent)
    ChangeWords.Half -> stringResource(R.string.scenarios_words_half)
    ChangeWords.NoneAtAll -> stringResource(R.string.scenarios_words_none)
    ChangeWords.NoChange -> stringResource(R.string.scenarios_words_no_change)
    is ChangeWords.AtMost -> stringResource(R.string.scenarios_words_at_most, words.amount)
    is ChangeWords.Paused -> pluralStringResource(R.plurals.scenarios_words_paused, words.months, words.months)
    is ChangeWords.Combined -> pluralStringResource(R.plurals.scenarios_words_combined, words.count, words.count)
}

@Composable
internal fun presetTitle(code: ScenarioPresetCode, trimCount: Int): String = when (code) {
    ScenarioPresetCode.TrimTop -> stringResource(R.string.scenarios_preset_trim_top, trimCount)
    ScenarioPresetCode.CapSpikes -> stringResource(R.string.scenarios_preset_cap_spikes)
    ScenarioPresetCode.MatchLastYear -> stringResource(R.string.scenarios_preset_match_last_year)
    ScenarioPresetCode.PauseTag -> stringResource(R.string.scenarios_preset_pause_tag)
    ScenarioPresetCode.BankLarge -> stringResource(R.string.scenarios_preset_bank_large)
}

@Composable
internal fun presetBody(preset: PresetUi): String = when (preset.code) {
    ScenarioPresetCode.TrimTop -> stringResource(
        R.string.scenarios_preset_trim_top_body,
        preset.trimCount,
        preset.trimCutPct,
    )

    ScenarioPresetCode.CapSpikes -> stringResource(R.string.scenarios_preset_cap_spikes_body)

    ScenarioPresetCode.MatchLastYear -> stringResource(R.string.scenarios_preset_match_last_year_body)

    ScenarioPresetCode.PauseTag ->
        preset.pausedTag?.let {
            pluralStringResource(R.plurals.scenarios_preset_pause_tag_body, preset.pauseMonths, it, preset.pauseMonths)
        } ?: stringResource(R.string.scenarios_preset_pause_tag_none)

    ScenarioPresetCode.BankLarge -> stringResource(R.string.scenarios_preset_bank_large_body, preset.largeFloor)
}

@Composable
internal fun blockText(block: ScenarioPresetBlock, preset: PresetUi): String = when (block) {
    ScenarioPresetBlock.NoFlexibleTags -> stringResource(R.string.scenarios_block_no_flexible)
    ScenarioPresetBlock.NoLastYear -> stringResource(R.string.scenarios_block_no_last_year)
    ScenarioPresetBlock.AtOrBelowLastYear -> stringResource(R.string.scenarios_block_at_last_year)
    ScenarioPresetBlock.NoLargeBuys -> stringResource(R.string.scenarios_block_no_large, preset.largeFloor)
    ScenarioPresetBlock.SavesNothing -> stringResource(R.string.scenarios_block_saves_nothing)
}

@Composable
internal fun durationText(months: Long): String {
    val years = months / ScenariosConstants.MONTHS_PER_YEAR
    val rest = months % ScenariosConstants.MONTHS_PER_YEAR
    return when {
        years == 0L -> countText(R.plurals.scenarios_months, months)

        rest == 0L -> countText(R.plurals.scenarios_years, years)

        else ->
            stringResource(
                R.string.scenarios_years_months,
                countText(R.plurals.scenarios_years, years),
                countText(R.plurals.scenarios_months, rest),
            )
    }
}

@Composable
private fun countText(plural: Int, count: Long): String =
    pluralStringResource(plural, count.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt(), count)
