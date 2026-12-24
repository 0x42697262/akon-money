package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.ScenarioRules
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScenariosSettingsTest {
    private val rules =
        ScenarioRules(
            windowMonths = 6,
            trimCount = 3,
            trimCutPct = 50,
            pausePresetMonths = 3,
            pauseMinMonths = 1,
            pauseMaxMonths = 12,
            largeFloorMinor = 200_000,
            solverMaxCutPct = 50,
            growthDefaultBp = 600,
            growthMaxBp = 1_200,
            growthStepBp = 50,
            chartYears = listOf(5, 10, 20),
            chartYearsDefault = 10,
            cutStepPct = 5,
            quickCutsPct = listOf(10, 25, 50, 100),
            capStepMinor = 10_000,
            capSliderPct = 120,
            defaultCutPct = 25,
            defaultPauseMonths = 2,
        )

    @Test
    fun `growth and years fall back to the rules when unset or out of range`() {
        assertEquals(600, ScenariosSettings.DEFAULT.growth(rules))
        assertEquals(10, ScenariosSettings.DEFAULT.years(rules))
        assertEquals(0, ScenariosSettings(growthBasisPoints = 0).growth(rules))
        assertEquals(1_200, ScenariosSettings(growthBasisPoints = 1_200).growth(rules))
        assertEquals(600, ScenariosSettings(growthBasisPoints = 1_201).growth(rules))
        assertEquals(20, ScenariosSettings(chartYears = 20).years(rules))
        assertEquals(10, ScenariosSettings(chartYears = 7).years(rules))
    }

    @Test
    fun `the goal and the set-aside count only in the currency they were entered in`() {
        val settings = ScenariosSettings.DEFAULT.withAmounts(20_000_000, 500_000, "PHP")
        assertEquals(20_000_000, settings.goal("PHP"))
        assertEquals(500_000, settings.setAside("PHP"))
        assertNull(settings.goal("USD"))
        assertNull(settings.setAside("USD"))
        val cleared = settings.withAmounts(null, 0, "PHP")
        assertEquals(ScenariosSettings.DEFAULT, cleared)
    }
}
