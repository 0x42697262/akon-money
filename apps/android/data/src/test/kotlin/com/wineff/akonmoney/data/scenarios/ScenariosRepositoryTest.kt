package com.wineff.akonmoney.data.scenarios

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.WhatIfCalls
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioPresetBlock
import com.wineff.akonmoney.domain.report.ScenarioPresetCode
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.SavedWhatIfRecord
import com.wineff.akonmoney.ffi.WhatIfBaselineRecord
import com.wineff.akonmoney.ffi.WhatIfChangeOut
import com.wineff.akonmoney.ffi.WhatIfEditInput
import com.wineff.akonmoney.ffi.WhatIfGoalOut
import com.wineff.akonmoney.ffi.WhatIfGrowthPointOut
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import com.wineff.akonmoney.ffi.ErrorCode as FfiErrorCode

private val tagRecord =
    WhatIfTagRecord(4, "Eating Out", "#FF9500", 200_000, 2_400_000, 180_000, 0, false, true, 240_000, 150_000)

private val baselineRecord = WhatIfBaselineRecord(2u, listOf(tagRecord), 3_200)

private val rulesOut =
    WhatIfRulesOut(
        6u, 3u, 50u, 3u, 1u, 12u, 200_000, 50u, 600u, 1_200u, 50u, listOf(5u, 10u, 20u), 10u, 5u,
        listOf(10u, 25u, 50u, 100u), 10_000, 120u, 25u, 2u,
    )

private val reportOut =
    WhatIfReportOut(
        rules = rulesOut,
        baseline = baselineRecord,
        baselineAnnualMinor = 2_438_400,
        presets =
        listOf(
            WhatIfPresetOut(
                WhatIfPresetCode.PAUSE_TAG,
                listOf(WhatIfRuleRecord("Eating Out", WhatIfRuleKind.ZERO_MONTHS, 3.0)),
                600_000,
                1,
                "Eating Out",
                null,
            ),
            WhatIfPresetOut(WhatIfPresetCode.MATCH_LAST_YEAR, emptyList(), 0, 0, null, WhatIfPresetBlock.NO_LAST_YEAR),
        ),
        historyCount = 120,
        window = listOf("2026-05", "2026-06"),
    )

private class ScenarioStore : FakeStore() {
    var saved: List<SavedWhatIfRecord> = emptyList()
    var unreadable = false
    val replaced = mutableListOf<List<SavedWhatIfRecord>>()
    val zones = mutableListOf<String>()

    override fun whatIfs(zoneId: String): WhatIfReportOut {
        zones += zoneId
        return reportOut
    }

    override fun savedWhatIfs(): List<SavedWhatIfRecord> {
        if (unreadable) throw FfiException.Validation(FfiErrorCode.SavedScenariosUnreadable, "unreadable")
        return saved
    }

    override fun replaceSavedWhatIfs(scenarios: List<SavedWhatIfRecord>) {
        if (unreadable) throw FfiException.Validation(FfiErrorCode.SavedScenariosUnreadable, "unreadable")
        replaced += scenarios
        saved = scenarios
    }
}

class ScenariosRepositoryTest {
    @Test
    fun `the report maps the baseline, presets with codes, the rules and the window`() = runTest {
        val store = ScenarioStore()
        val repository = ScenariosRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val report = repository.report().first()
        assertEquals(listOf(YearMonth.of(2026, 5), YearMonth.of(2026, 6)), report.window)
        assertEquals("Eating Out", report.baseline.tags.single().name)
        assertEquals(200_000, report.baseline.tags.single().monthlyMinor)
        assertEquals(3_200, report.baseline.untaggedMonthlyMinor)
        assertEquals(ScenarioPresetCode.PauseTag, report.presets.first().code)
        assertEquals(
            ScenarioRule("Eating Out", ScenarioRuleKind.ZeroMonths, 3.0),
            report.presets.first().rules.single(),
        )
        assertEquals(ScenarioPresetBlock.NoLastYear, report.presets.last().block)
        assertEquals(listOf(5, 10, 20), report.rules.chartYears)
        assertEquals(10_000, report.rules.capStepMinor)
        assertEquals(120, report.historyCount)
        assertEquals(1, store.zones.size)
    }

    @Test
    fun `saved what-ifs read and replace through the store with kebab kinds kept as kinds`() = runTest {
        val store = ScenarioStore()
        val rule = WhatIfRuleRecord("Eating Out", WhatIfRuleKind.MULTIPLIER, 0.5)
        store.saved = listOf(SavedWhatIfRecord("Less eating out", listOf(rule)))
        val repository = ScenariosRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val saved = repository.saved().first()
        assertEquals(
            listOf(
                SavedScenario("Less eating out", listOf(ScenarioRule("Eating Out", ScenarioRuleKind.Multiplier, 0.5))),
            ),
            saved,
        )
        val next = saved + SavedScenario("Cap", listOf(ScenarioRule("Fun", ScenarioRuleKind.CapMonthly, 3_000.0)))
        repository.replaceSaved(next)
        assertEquals(WhatIfRuleKind.CAP_MONTHLY, store.replaced.single().last().rules.single().kind)
        assertEquals(next, repository.saved().first())
    }

    @Test
    fun `an unreadable saved value fails with its code on read and write`() = runTest {
        val store = ScenarioStore().apply { unreadable = true }
        val repository = ScenariosRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val read = assertFailsWith<DomainError> { repository.saved().first() }
        assertEquals(ErrorCode.SavedScenariosUnreadable, read.code)
        val write = assertFailsWith<DomainError> { repository.replaceSaved(emptyList()) }
        assertEquals(ErrorCode.SavedScenariosUnreadable, write.code)
    }

    @Test
    fun `apply, solve, goal and rule pass the baseline back and map the answers`() = runTest {
        val applied = mutableListOf<Pair<WhatIfBaselineRecord, Int>>()
        val calls =
            WhatIfCalls(
                apply = { baseline, rules, growth, years ->
                    applied += baseline to growth
                    WhatIfImpactOut(
                        2_438_400,
                        1_838_400,
                        600_000,
                        50_000,
                        24.6,
                        listOf(
                            WhatIfTagImpactOut(
                                "Eating Out", 4, 200_000, 150_000, 2_400_000, 1_800_000, 600_000,
                                WhatIfChangeOut(rules.single().kind, 1, 0, 0, 3u), true,
                            ),
                        ),
                        (0..years).map { WhatIfGrowthPointOut(it.toUInt(), it * 600_000L) },
                    )
                },
                solve = { _, target, leaveBills ->
                    com.wineff.akonmoney.ffi.WhatIfProposalOut(
                        listOf(WhatIfRuleRecord("Eating Out", WhatIfRuleKind.MULTIPLIER, 0.75)),
                        target,
                        if (leaveBills) target else 0,
                    )
                },
                goal = { goal, setAside, _ -> WhatIfGoalOut(goal / setAside, 1) },
                limit = { text, code -> if (text == "0" && code == "PHP") 0L else 1L },
                rule = { tag, edit, _ ->
                    val months = (edit as WhatIfEditInput.Pause).months.toDouble()
                    WhatIfRuleRecord(tag, WhatIfRuleKind.ZERO_MONTHS, months)
                },
            )
        val store = ScenarioStore()
        val repository =
            ScenariosRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler), whatIf = calls))
        val baseline = repository.report().first().baseline
        val rule = repository.rule("Eating Out", ScenarioEdit.Pause(3), 2)
        assertEquals(ScenarioRule("Eating Out", ScenarioRuleKind.ZeroMonths, 3.0), rule)
        val impact = repository.apply(baseline, listOf(rule), 650, 2)
        assertEquals(baselineRecord to 650, applied.single())
        assertEquals(3, impact.tags.single().change?.pauseMonths)
        assertEquals(listOf(0L, 600_000L, 1_200_000L), impact.growth.map { it.valueMinor })
        assertEquals(1_000, repository.solve(baseline, 1_000, true).achievedMinor)
        assertEquals(GoalTimeline(40, 1), repository.goal(20_000_000, 500_000, 0))
        assertEquals(0L, repository.limit("0", "PHP"))
    }
}
