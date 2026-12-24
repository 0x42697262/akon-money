package com.wineff.akonmoney.ui.feature.settings

import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioBaseline
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioProposal
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import kotlinx.coroutines.flow.Flow

class FakeScenariosRules : ScenariosRepository {
    override fun report(): Flow<ScenariosReport> = throw UnsupportedOperationException()

    override fun saved(): Flow<List<SavedScenario>> = throw UnsupportedOperationException()

    override suspend fun replaceSaved(scenarios: List<SavedScenario>) = throw UnsupportedOperationException()

    override suspend fun apply(
        baseline: ScenarioBaseline,
        rules: List<ScenarioRule>,
        growthBasisPoints: Int,
        years: Int,
    ): ScenarioImpact = throw UnsupportedOperationException()

    override suspend fun solve(baseline: ScenarioBaseline, targetMinor: Long, leaveBills: Boolean): ScenarioProposal =
        throw UnsupportedOperationException()

    override suspend fun goal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): GoalTimeline? =
        throw UnsupportedOperationException()

    override suspend fun rule(tag: String, edit: ScenarioEdit, exponent: Int): ScenarioRule =
        throw UnsupportedOperationException()

    override suspend fun limit(text: String, currencyCode: String): Long = throw UnsupportedOperationException()

    override suspend fun rules(): ScenarioRules = SETTINGS_SCENARIO_RULES
}

val SETTINGS_SCENARIO_RULES =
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
