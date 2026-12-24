package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.ScenarioRules

data class ScenariosSettings(
    val growthBasisPoints: Int? = null,
    val chartYears: Int? = null,
    val goalMinor: Long? = null,
    val setAsideMinor: Long? = null,
    val currency: String? = null,
) {
    fun growth(rules: ScenarioRules): Int =
        growthBasisPoints?.takeIf { it in 0..rules.growthMaxBp } ?: rules.growthDefaultBp

    fun years(rules: ScenarioRules): Int = chartYears?.takeIf { it in rules.chartYears } ?: rules.chartYearsDefault

    fun goal(mainCode: String): Long? = goalMinor?.takeIf { it > 0 && currency == mainCode }

    fun setAside(mainCode: String): Long? = setAsideMinor?.takeIf { it > 0 && currency == mainCode }

    fun withGrowth(basisPoints: Int?, years: Int?): ScenariosSettings =
        copy(growthBasisPoints = basisPoints, chartYears = years)

    fun withAmounts(goalMinor: Long?, setAsideMinor: Long?, mainCode: String): ScenariosSettings {
        val goal = goalMinor?.takeIf { it > 0 }
        val setAside = setAsideMinor?.takeIf { it > 0 }
        val any = goal != null || setAside != null
        return copy(goalMinor = goal, setAsideMinor = setAside, currency = mainCode.takeIf { any })
    }

    companion object {
        val DEFAULT = ScenariosSettings()
    }
}
