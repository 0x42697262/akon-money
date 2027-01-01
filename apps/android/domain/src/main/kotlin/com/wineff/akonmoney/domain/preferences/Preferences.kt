package com.wineff.akonmoney.domain.preferences

import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.UnusualDayRule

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

enum class WeekStart {
    Monday,
    Sunday,
}

enum class MonthlyTotalsRange {
    LastTwelveMonths,
    SelectedPeriod,
}

enum class SwipeDelete {
    Left,
    Right,
    Off,
}

enum class RowStyle {
    TagsFirst,
    NotesFirst,
}

enum class TagIconsMode {
    Circle,
    Pills,
    Both,
    Off,
}

enum class EmptyNoteMode {
    Default,
    Empty,
    Custom,
}

enum class ChartSelectMode {
    Multi,
    Tri,
}

enum class RepeatLabel {
    FirstTag,
    Note,
}

enum class AddButtonStyle {
    Sheet,
    SpeedDial,
}

enum class PayeeTagMode {
    UsualTags,
    MostUsedTag,
    MostCommonSet,
}

enum class HistoryGroup {
    None,
    Day,
    Week,
    Month,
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
    val homeStartLastViewed: Boolean = false,
    val homeLastPage: HomePage = HomePage.Pace,
    val historyStartPage: HistoryPage = HistoryPage.Timeline,
    val historyStartLastViewed: Boolean = false,
    val historyLastPage: HistoryPage = HistoryPage.Timeline,
    val insightsGroupBy: GroupBy = GroupBy.Category,
    val breakdownGroupBy: GroupBy = GroupBy.Tag,
    val insightsPeriod: InsightsPeriod = InsightsPeriod(),
    val showTransactionIds: Boolean = false,
    val modifiableTagIds: Boolean = false,
    val categories: List<String> = PreferenceDefaults.categories,
    val tagOrder: List<Long> = emptyList(),
    val income: Income = PreferenceDefaults.income,
    val onlineRates: Boolean = true,
    val addSheetCurrencyCodes: List<String> = emptyList(),
    val unusualDays: UnusualDayRule = UnusualDayRule.DEFAULT,
    val weekStart: WeekStart = WeekStart.Monday,
    val mostUsedTagCount: Int = DomainConstants.DEFAULT_MOST_USED_TAGS,
    val swipeDelete: SwipeDelete = SwipeDelete.Left,
    val insightsMonthlyRange: MonthlyTotalsRange = MonthlyTotalsRange.LastTwelveMonths,
    val tagIcons: Map<Long, String> = emptyMap(),
    val rowStyle: RowStyle = RowStyle.TagsFirst,
    val tagIconsMode: TagIconsMode = TagIconsMode.Circle,
    val emptyNoteMode: EmptyNoteMode = EmptyNoteMode.Default,
    val emptyNoteText: String = "",
    val historyGroup: HistoryGroup = HistoryGroup.None,
    val headerTapFilter: Boolean = true,
    val repeatLabel: RepeatLabel = RepeatLabel.FirstTag,
    val chartSelectMode: ChartSelectMode = ChartSelectMode.Multi,
    val addButtonStyle: AddButtonStyle = AddButtonStyle.Sheet,
    val payeeTagMode: PayeeTagMode = PayeeTagMode.UsualTags,
    val recentColors: List<String> = emptyList(),
    val momentum: MomentumSettings = MomentumSettings.DEFAULT,
    val impulse: ImpulseSettings = ImpulseSettings.DEFAULT,
    val scenarios: ScenariosSettings = ScenariosSettings.DEFAULT,
) {
    val homeOpensOn: HomePage get() = if (homeStartLastViewed) homeLastPage else homeStartPage

    val historyOpensOn: HistoryPage get() = if (historyStartLastViewed) historyLastPage else historyStartPage

    fun addSheetCurrencies(mainCode: String): List<String> =
        (listOf(mainCode) + addSheetCurrencyCodes.ifEmpty { DomainConstants.DEFAULT_ADD_SHEET_CURRENCIES }).distinct()
}
