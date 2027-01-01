package com.wineff.akonmoney.ui.feature.tags

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.AppStateEntry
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
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update

val DAILY_FOOD = Tag(0, "Daily Food", "#FF9500", "Food", false)
val GROCERY = Tag(1, "Grocery", "#34C759", "Food", false)
val COFFEE = Tag(3, "Coffee", "#A2845E", "Food", false)
val ELECTRICITY = Tag(12, "Electricity", "#FF3B30", "Bills", false)
val INTERNET = Tag(15, "Internet", "#FF2D55", "Bills", false)
val SAVINGS = Tag(72, "Savings", "#8E8E93", "Banking", true)
val TRAVEL = Tag(80, "Travel", "#5856D6", "Trips", false)
val SAMPLE_TAGS = listOf(DAILY_FOOD, GROCERY, COFFEE, ELECTRICITY, INTERNET, SAVINGS, TRAVEL)
val SAMPLE_USAGE = mapOf(0L to 1_204L, 1L to 287L, 3L to 311L, 12L to 34L, 15L to 33L, 72L to 12L, 80L to 0L)

class FakeTagRepository(initial: List<Tag> = SAMPLE_TAGS, usage: Map<Long, Long> = SAMPLE_USAGE) : TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    val items = MutableStateFlow(initial)
    private val uses = MutableStateFlow(usage)
    val created = mutableListOf<TagDraft>()
    val updated = mutableListOf<Pair<Long, TagDraft>>()
    val deleted = mutableListOf<Long>()
    val renames = mutableListOf<Pair<String, String>>()
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1

    override fun tags(): Flow<List<Tag>> = items

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(items.value.take(limit))

    override fun payeeUsualWindow(): Int = 20

    override fun usage(): Flow<Map<Long, Long>> = uses

    override suspend fun renameCategory(from: String, to: String): Int {
        if (to.isBlank()) throw DomainError.Validation(ErrorCode.CategoryNameRequired, "category name is required")
        renames += from to to
        val moved = items.value.count { it.category == from }
        items.update { list -> list.map { if (it.category == from) it.copy(category = to.trim()) else it } }
        return moved
    }

    override suspend fun create(draft: TagDraft): Tag {
        checkUnique(draft, null)
        created += draft
        val tag = Tag(draft.id ?: nextId++, draft.name, draft.color, draft.category, draft.isTransfer)
        items.update { it + tag }
        return tag
    }

    override suspend fun update(id: Long, draft: TagDraft): Tag {
        checkUnique(draft, id)
        updated += id to draft
        val tag = Tag(draft.id ?: id, draft.name, draft.color, draft.category, draft.isTransfer)
        items.update { list -> list.map { if (it.id == id) tag else it } }
        return tag
    }

    override suspend fun delete(id: Long) {
        deleted += id
        items.update { list -> list.filterNot { it.id == id } }
    }

    private fun checkUnique(draft: TagDraft, self: Long?) {
        val others = items.value.filterNot { it.id == self }
        if (others.any { it.name == draft.name }) {
            throw DomainError.Validation(ErrorCode.TagNameTaken, "a tag with that name already exists")
        }
        if (draft.id != null && draft.id != self && others.any { it.id == draft.id }) {
            throw DomainError.Validation(ErrorCode.TagIdOrNameTaken, "a tag with that ID or name already exists")
        }
    }
}

class FakePreferencesRepository(initial: Preferences = Preferences()) : PreferencesRepository {
    val prefs = MutableStateFlow(initial)
    val categoryWrites = mutableListOf<List<String>>()
    val tagOrderWrites = mutableListOf<List<Long>>()

    override fun preferences(): Flow<Preferences> = prefs

    override fun entries(): Flow<List<AppStateEntry>> = flowOf(emptyList())

    override suspend fun setThemeMode(mode: ThemeMode) = prefs.update { it.copy(themeMode = mode) }

    override suspend fun setThemePreset(preset: ThemePreset) = prefs.update { it.copy(themePreset = preset) }

    override suspend fun setPureBlack(enabled: Boolean) = prefs.update { it.copy(pureBlack = enabled) }

    override suspend fun setDynamicColor(enabled: Boolean) = prefs.update { it.copy(dynamicColor = enabled) }

    override suspend fun setHomeStartPage(page: HomePage) = prefs.update { it.copy(homeStartPage = page) }

    override suspend fun setHistoryStartPage(page: HistoryPage) = prefs.update { it.copy(historyStartPage = page) }

    override suspend fun setInsightsGroupBy(groupBy: GroupBy) = prefs.update { it.copy(insightsGroupBy = groupBy) }

    override suspend fun setInsightsPeriod(period: InsightsPeriod) = prefs.update { it.copy(insightsPeriod = period) }

    override suspend fun setShowTransactionIds(enabled: Boolean) =
        prefs.update { it.copy(showTransactionIds = enabled) }

    override suspend fun setModifiableTagIds(enabled: Boolean) = prefs.update { it.copy(modifiableTagIds = enabled) }

    override suspend fun setCategories(categories: List<String>) {
        categoryWrites += listOf(categories)
        prefs.update { it.copy(categories = categories) }
    }

    override suspend fun setTagOrder(tagIds: List<Long>) {
        tagOrderWrites += listOf(tagIds)
        prefs.update { it.copy(tagOrder = tagIds) }
    }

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

    override suspend fun setTagIcon(tagId: Long, icon: String?) = prefs.update {
        it.copy(tagIcons = if (icon == null) it.tagIcons - tagId else it.tagIcons + (tagId to icon))
    }
}
