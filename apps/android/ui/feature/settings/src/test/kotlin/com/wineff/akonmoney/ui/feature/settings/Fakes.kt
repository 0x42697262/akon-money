package com.wineff.akonmoney.ui.feature.settings

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvImportResult
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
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
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.LocalDate

class FakeDebugLog(lines: List<String> = emptyList(), enabled: Boolean = false) : DebugLogRepository {
    val entries = MutableStateFlow(lines)
    val enabled = MutableStateFlow(enabled)
    val exports = mutableListOf<FileLocation>()
    var failExport = false

    override fun info(): Flow<DebugLogInfo> = entries.map { list ->
        DebugLogInfo(enabled.value, list.sumOf { it.length + 1 }.toLong(), list.size)
    }

    override fun lines(): Flow<List<String>> = entries

    override suspend fun setEnabled(enabled: Boolean) {
        this.enabled.value = enabled
        entries.update { it + "set_debug_logging enabled=$enabled outcome=ok" }
    }

    override suspend fun clear() {
        entries.value = emptyList()
    }

    override suspend fun export(target: FileLocation) {
        if (failExport) throw DomainError.Storage("disk full")
        exports += target
    }

    override fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>) = Unit
}

class FakeBackup(private val stats: DbStats) : BackupRepository {
    override fun stats(): Flow<DbStats> = flowOf(stats)

    override suspend fun validate(source: FileLocation) =
        BackupSummary(stats.expenseCount, stats.tagCount, stats.schemaVersion)

    override suspend fun restore(source: FileLocation) = Unit

    override suspend fun snapshot(target: FileLocation): Long = 0

    override suspend fun defaultCsvColumns(): List<CsvColumn> = emptyList()

    override suspend fun exportCsv(columns: List<CsvColumn>): ByteArray = ByteArray(0)

    override suspend fun exportCsv(columns: List<CsvColumn>, target: FileLocation): Int = 0

    override suspend fun importCsv(bytes: ByteArray): CsvImportResult = CsvImportResult(0, 0)

    override suspend fun importCsv(source: FileLocation): CsvImportResult = CsvImportResult(0, 0)
}

class FakePreferencesRepository(initial: Preferences = Preferences()) : PreferencesRepository {
    val prefs = MutableStateFlow(initial)

    override fun preferences(): Flow<Preferences> = prefs

    override fun entries(): Flow<List<AppStateEntry>> = flowOf(emptyList())

    override suspend fun setThemeMode(mode: ThemeMode) = prefs.update { it.copy(themeMode = mode) }

    override suspend fun setThemePreset(preset: ThemePreset) = prefs.update { it.copy(themePreset = preset) }

    override suspend fun setPureBlack(enabled: Boolean) = prefs.update { it.copy(pureBlack = enabled) }

    override suspend fun setDynamicColor(enabled: Boolean) = prefs.update { it.copy(dynamicColor = enabled) }

    override suspend fun setHomeStartPage(page: HomePage) =
        prefs.update { it.copy(homeStartPage = page, homeStartLastViewed = false) }

    override suspend fun setHistoryStartPage(page: HistoryPage) =
        prefs.update { it.copy(historyStartPage = page, historyStartLastViewed = false) }

    override suspend fun setInsightsGroupBy(groupBy: GroupBy) = prefs.update { it.copy(insightsGroupBy = groupBy) }

    override suspend fun setInsightsPeriod(period: InsightsPeriod) = prefs.update { it.copy(insightsPeriod = period) }

    override suspend fun setShowTransactionIds(enabled: Boolean) =
        prefs.update { it.copy(showTransactionIds = enabled) }

    override suspend fun setModifiableTagIds(enabled: Boolean) = prefs.update { it.copy(modifiableTagIds = enabled) }

    override suspend fun setCategories(categories: List<String>) = prefs.update { it.copy(categories = categories) }

    override suspend fun setTagOrder(tagIds: List<Long>) = prefs.update { it.copy(tagOrder = tagIds) }

    override suspend fun setIncome(income: Income) = prefs.update { it.copy(income = income) }

    override suspend fun setOnlineRates(enabled: Boolean) = prefs.update { it.copy(onlineRates = enabled) }

    override suspend fun setAddSheetCurrencies(codes: List<String>) =
        prefs.update { it.copy(addSheetCurrencyCodes = codes) }

    override suspend fun setHomeStartLastViewed() = prefs.update { it.copy(homeStartLastViewed = true) }

    override suspend fun setHomeLastPage(page: HomePage) = prefs.update { it.copy(homeLastPage = page) }

    override suspend fun setHistoryStartLastViewed() = prefs.update { it.copy(historyStartLastViewed = true) }

    override suspend fun setHistoryLastPage(page: HistoryPage) = prefs.update { it.copy(historyLastPage = page) }

    override suspend fun setUnusualDayFactor(factor: Double) =
        prefs.update { it.copy(unusualDays = it.unusualDays.copy(factor = factor)) }

    override suspend fun setUnusualDayMax(maxPerMonth: Int) =
        prefs.update { it.copy(unusualDays = it.unusualDays.copy(maxPerMonth = maxPerMonth)) }

    override suspend fun setWeekStart(weekStart: WeekStart) = prefs.update { it.copy(weekStart = weekStart) }

    override suspend fun setMostUsedTagCount(count: Int) = prefs.update { it.copy(mostUsedTagCount = count) }

    override suspend fun setSwipeDelete(swipe: SwipeDelete) = prefs.update { it.copy(swipeDelete = swipe) }

    override suspend fun setInsightsMonthlyRange(range: MonthlyTotalsRange) = prefs.update {
        it.copy(insightsMonthlyRange = range)
    }

    override suspend fun setRowStyle(style: RowStyle) = prefs.update { it.copy(rowStyle = style) }

    override suspend fun setTagIconsMode(mode: TagIconsMode) = prefs.update { it.copy(tagIconsMode = mode) }

    override suspend fun setChartSelectMode(value: ChartSelectMode) = prefs.update { it.copy(chartSelectMode = value) }

    override suspend fun setAddButtonStyle(value: AddButtonStyle) = prefs.update { it.copy(addButtonStyle = value) }

    override suspend fun setPayeeTagMode(value: PayeeTagMode) = prefs.update { it.copy(payeeTagMode = value) }

    override suspend fun setBreakdownGroupBy(groupBy: GroupBy) = prefs.update { it.copy(breakdownGroupBy = groupBy) }

    override suspend fun setRecentColors(colors: List<String>) = prefs.update { it.copy(recentColors = colors) }

    override suspend fun setMomentumSettings(settings: MomentumSettings) = prefs.update { it.copy(momentum = settings) }

    override suspend fun setImpulseSettings(settings: ImpulseSettings) = prefs.update { it.copy(impulse = settings) }

    override suspend fun setScenariosSettings(settings: ScenariosSettings) =
        prefs.update { it.copy(scenarios = settings) }

    override suspend fun resetInsightsFilter() = prefs.update {
        it.copy(insightsGroupBy = Preferences().insightsGroupBy)
    }

    override suspend fun resetTagIcons() = prefs.update { it.copy(tagIcons = emptyMap()) }

    override suspend fun setRepeatLabel(value: RepeatLabel) = prefs.update { it.copy(repeatLabel = value) }

    override suspend fun setEmptyNoteMode(mode: EmptyNoteMode) = prefs.update { it.copy(emptyNoteMode = mode) }

    override suspend fun setEmptyNoteText(text: String) = prefs.update { it.copy(emptyNoteText = text) }

    override suspend fun setHistoryGroup(group: HistoryGroup) = prefs.update { it.copy(historyGroup = group) }

    override suspend fun setHeaderTapFilter(enabled: Boolean) = prefs.update { it.copy(headerTapFilter = enabled) }

    override suspend fun setTagIcon(tagId: Long, icon: String?) = Unit
}

val PHP = Currency("PHP", "₱", 2, onlineRates = true)
val USD = Currency("USD", "$", 2, onlineRates = true)
val JPY = Currency("JPY", "¥", 0, onlineRates = true)
val EUR = Currency("EUR", "€", 2, onlineRates = true)
val AED = Currency("AED", "AED", 2, onlineRates = false)
val ALL_CURRENCIES = listOf(EUR, USD, JPY, PHP, AED)

class FakeCurrencyRepository(main: Currency = PHP) : CurrencyRepository {
    val main = MutableStateFlow(main)
    val saved = MutableStateFlow<List<SavedRate>>(emptyList())
    val requested = mutableListOf<String>()
    var change: (String) -> Flow<MainCurrencyChange> = { flowOf() }
    var refreshes = 0

    override suspend fun currencies(): List<Currency> = ALL_CURRENCIES

    override fun mainCurrency(): Flow<Currency> = main

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long = 0

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long =
        throw UnsupportedOperationException()

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution =
        throw UnsupportedOperationException()

    override suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate =
        throw UnsupportedOperationException()

    override suspend fun refreshProvisional(): Int {
        refreshes += 1
        return 0
    }

    override fun savedRates(): Flow<List<SavedRate>> = saved

    override fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String>,
    ): Flow<MainCurrencyChange> {
        requested += currencyCode
        return change(currencyCode)
    }
}

val RENT_TAG = Tag(36L, "Rent", "#8E8E93", "Bills", isTransfer = false)
val BILLS_TAG = Tag(37L, "Bills", "#8E8E93", "Bills", isTransfer = false)

class FakeTagRepository(initial: List<Tag> = listOf(RENT_TAG, BILLS_TAG), private val window: Int = 20) :
    TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    val items = MutableStateFlow(initial)

    override fun tags(): Flow<List<Tag>> = items

    override fun mostUsed(limit: Int): Flow<List<Tag>> = items.map { it.take(limit) }

    override fun payeeUsualWindow(): Int = window

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = throw UnsupportedOperationException()

    override suspend fun update(id: Long, draft: TagDraft): Tag = throw UnsupportedOperationException()

    override suspend fun delete(id: Long) = Unit
}
