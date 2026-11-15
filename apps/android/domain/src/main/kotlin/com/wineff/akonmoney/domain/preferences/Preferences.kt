package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.report.GroupBy

enum class ThemeMode {
    Light,
    System,
    Dark,
}

enum class ThemePreset {
    Default,
    Catppuccin,
    GreenApple,
    Lavender,
    MidnightDusk,
    Nord,
    Strawberry,
    Tako,
    TealTurquoise,
    TidalWave,
    TokyoNight,
    YinYang,
    Yotsuba,
    Monochrome,
}

enum class HomePage {
    Pace,
    Breakdown,
    Calendar,
}

enum class HistoryPage {
    Timeline,
    Months,
}

data class Income(val before: String, val now: String)

object PreferenceDefaults {
    val categories: List<String> =
        listOf("Food", "Bills", "Shopping", "Investment", "Health", "Banking", "Giving", "Other", "Custom")
    val income: Income = Income(before = "", now = "")
}

data class Preferences(
    val themeMode: ThemeMode = ThemeMode.System,
    val themePreset: ThemePreset = ThemePreset.Default,
    val pureBlack: Boolean = false,
    val dynamicColor: Boolean = false,
    val homeStartPage: HomePage = HomePage.Pace,
    val historyStartPage: HistoryPage = HistoryPage.Timeline,
    val insightsGroupBy: GroupBy = GroupBy.Category,
    val showTransactionIds: Boolean = false,
    val modifiableTagIds: Boolean = false,
    val categories: List<String> = PreferenceDefaults.categories,
    val tagOrder: List<Long> = emptyList(),
    val income: Income = PreferenceDefaults.income,
    val onlineRates: Boolean = true,
)
