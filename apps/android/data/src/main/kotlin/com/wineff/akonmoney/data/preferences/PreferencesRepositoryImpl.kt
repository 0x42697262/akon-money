package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import kotlinx.coroutines.flow.Flow

internal fun CoreSession.appStateValues(): Map<String, String> = store.listAppState().associate { it.key to it.value }

internal class PreferencesRepositoryImpl(private val runner: CoreRunner) : PreferencesRepository {
    private val audit = StoredValueAudit(runner.log)

    override fun preferences(): Flow<Preferences> = runner.observe {
        val raw = appStateValues()
        audit.observe(PreferenceCodec.malformedKeys(raw))
        PreferenceCodec.decode(raw)
    }

    override fun entries(): Flow<List<AppStateEntry>> = runner.observe { store.listAppState().map { it.toDomain() } }

    override suspend fun setThemeMode(mode: ThemeMode) =
        put(PreferenceKeys.THEME_MODE, PreferenceCodec.encodeThemeMode(mode))

    override suspend fun setThemePreset(preset: ThemePreset) =
        put(PreferenceKeys.THEME_PRESET, PreferenceCodec.encodeThemePreset(preset))

    override suspend fun setPureBlack(enabled: Boolean) = putBoolean(PreferenceKeys.PURE_BLACK, enabled)

    override suspend fun setDynamicColor(enabled: Boolean) = putBoolean(PreferenceKeys.DYNAMIC_COLOR, enabled)

    override suspend fun setHomeStartPage(page: HomePage) =
        put(PreferenceKeys.HOME_START_PAGE, PreferenceCodec.encodeHomePage(page))

    override suspend fun setHistoryStartPage(page: HistoryPage) =
        put(PreferenceKeys.HISTORY_START_PAGE, PreferenceCodec.encodeHistoryPage(page))

    override suspend fun setInsightsGroupBy(groupBy: GroupBy) = runner.write {
        val saved = appStateValues()[PreferenceKeys.DASHBOARD_FILTER]
        store.putAppState(PreferenceKeys.DASHBOARD_FILTER, PreferenceCodec.withGroupBy(saved, groupBy))
        Unit
    }

    override suspend fun setInsightsPeriod(period: InsightsPeriod) =
        put(PreferenceKeys.INSIGHTS_PERIOD, PreferenceCodec.encodeInsightsPeriod(period))

    override suspend fun setShowTransactionIds(enabled: Boolean) =
        putBoolean(PreferenceKeys.SHOW_TRANSACTION_IDS, enabled)

    override suspend fun setModifiableTagIds(enabled: Boolean) = putBoolean(PreferenceKeys.MODIFIABLE_TAG_IDS, enabled)

    override suspend fun setCategories(categories: List<String>) =
        put(PreferenceKeys.CATEGORIES, PreferenceCodec.encodeCategories(categories))

    override suspend fun setTagOrder(tagIds: List<Long>) =
        put(PreferenceKeys.TAG_ORDER, PreferenceCodec.encodeTagOrder(tagIds))

    override suspend fun setIncome(income: Income) = put(PreferenceKeys.INCOME, PreferenceCodec.encodeIncome(income))

    override suspend fun setOnlineRates(enabled: Boolean) = putBoolean(PreferenceKeys.ONLINE_RATES, enabled)

    override suspend fun setAddSheetCurrencies(codes: List<String>) =
        put(PreferenceKeys.ADD_SHEET_CURRENCIES, PreferenceCodec.encodeCodes(codes))

    override suspend fun setHomeStartLastViewed() = put(PreferenceKeys.HOME_START_PAGE, PreferenceCodec.LAST_VIEWED)

    override suspend fun setHomeLastPage(page: HomePage) =
        put(PreferenceKeys.HOME_LAST_PAGE, PreferenceCodec.encodeHomePage(page))

    override suspend fun setHistoryStartLastViewed() =
        put(PreferenceKeys.HISTORY_START_PAGE, PreferenceCodec.LAST_VIEWED)

    override suspend fun setHistoryLastPage(page: HistoryPage) =
        put(PreferenceKeys.HISTORY_LAST_PAGE, PreferenceCodec.encodeHistoryPage(page))

    override suspend fun setUnusualDayFactor(factor: Double) =
        put(PreferenceKeys.UNUSUAL_DAY_FACTOR, PreferenceCodec.encodeFactor(factor))

    override suspend fun setUnusualDayMax(maxPerMonth: Int) =
        put(PreferenceKeys.UNUSUAL_DAY_MAX, PreferenceCodec.encodeCount(maxPerMonth))

    override suspend fun setWeekStart(weekStart: WeekStart) =
        put(PreferenceKeys.WEEK_START, PreferenceCodec.encodeWeekStart(weekStart))

    override suspend fun setMostUsedTagCount(count: Int) =
        put(PreferenceKeys.MOST_USED_TAGS, PreferenceCodec.encodeCount(count))

    override suspend fun setInsightsMonthlyRange(range: MonthlyTotalsRange) =
        put(PreferenceKeys.INSIGHTS_MONTHLY_RANGE, PreferenceCodec.encodeMonthlyTotalsRange(range))

    override suspend fun setSwipeDelete(swipe: SwipeDelete) =
        put(PreferenceKeys.SWIPE_DELETE, PreferenceCodec.encodeSwipeDelete(swipe))

    override suspend fun setTagIcon(tagId: Long, icon: String?) = runner.write {
        PreferenceCodec.withTagIcon(appStateValues()[PreferenceKeys.TAG_ICONS], tagId, icon)
            ?.let { store.putAppState(PreferenceKeys.TAG_ICONS, it) }
        Unit
    }

    override suspend fun resetTagIcons() = reset(PreferenceKeys.TAG_ICONS, PreferenceCodec.encodeTagIcons(emptyMap()))

    override suspend fun resetInsightsFilter() =
        reset(PreferenceKeys.DASHBOARD_FILTER, PreferenceCodec.defaultInsightsFilter())

    override suspend fun setRowStyle(style: RowStyle) =
        put(PreferenceKeys.ROW_STYLE, PreferenceCodec.encodeRowStyle(style))

    override suspend fun setTagIconsMode(mode: TagIconsMode) =
        put(PreferenceKeys.TAG_ICONS_MODE, PreferenceCodec.encodeTagIconsMode(mode))

    override suspend fun setEmptyNoteMode(mode: EmptyNoteMode) =
        put(PreferenceKeys.EMPTY_NOTE_MODE, PreferenceCodec.encodeEmptyNoteMode(mode))

    override suspend fun setEmptyNoteText(text: String) =
        put(PreferenceKeys.EMPTY_NOTE_TEXT, text.take(DomainConstants.MAX_NOTE_LENGTH))

    override suspend fun setHistoryGroup(group: HistoryGroup) =
        put(PreferenceKeys.HISTORY_GROUP, PreferenceCodec.encodeHistoryGroup(group))

    override suspend fun setHeaderTapFilter(enabled: Boolean) = putBoolean(PreferenceKeys.HEADER_TAP_FILTER, enabled)

    override suspend fun setBreakdownGroupBy(groupBy: GroupBy) =
        put(PreferenceKeys.BREAKDOWN_GROUP, PreferenceCodec.encodeBreakdownGroup(groupBy))

    override suspend fun setChartSelectMode(value: ChartSelectMode) =
        put(PreferenceKeys.CHART_SELECT_MODE, PreferenceCodec.encodeChartSelectMode(value))

    override suspend fun setAddButtonStyle(value: AddButtonStyle) =
        put(PreferenceKeys.ADD_BUTTON_STYLE, PreferenceCodec.encodeAddButtonStyle(value))

    override suspend fun setPayeeTagMode(value: PayeeTagMode) =
        put(PreferenceKeys.PAYEE_TAG_MODE, PreferenceCodec.encodePayeeTagMode(value))

    override suspend fun setRecentColors(colors: List<String>) =
        put(PreferenceKeys.RECENT_COLORS, PreferenceCodec.encodeCodes(colors))

    override suspend fun setRepeatLabel(value: RepeatLabel) =
        put(PreferenceKeys.REPEAT_LABEL, PreferenceCodec.encodeRepeatLabel(value))

    override suspend fun setMomentumSettings(settings: MomentumSettings) =
        put(PreferenceKeys.MOMENTUM_SETTINGS, PreferenceCodec.encodeMomentumSettings(settings))

    override suspend fun setImpulseSettings(settings: ImpulseSettings) =
        put(PreferenceKeys.IMPULSE_SETTINGS, PreferenceCodec.encodeImpulseSettings(settings))

    override suspend fun setScenariosSettings(settings: ScenariosSettings) =
        put(PreferenceKeys.SCENARIOS_SETTINGS, PreferenceCodec.encodeScenariosSettings(settings))

    private suspend fun reset(key: String, value: String) {
        put(key, value)
        audit.reset(key)
    }

    private suspend fun putBoolean(key: String, value: Boolean) = put(key, PreferenceCodec.encodeBoolean(value))

    private suspend fun put(key: String, value: String) {
        runner.write { store.putAppState(key, value) }
    }
}
