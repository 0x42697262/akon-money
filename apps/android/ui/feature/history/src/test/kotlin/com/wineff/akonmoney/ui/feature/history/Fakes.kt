package com.wineff.akonmoney.ui.feature.history

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.RateNeed
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.SavedRate
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.model.UsualNext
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
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.LocalDate

val PHP = Currency("PHP", "₱", 2, true)
val FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
val TRANSPORT = Tag(2, "Transport", "#30B0C7", "Other", false)
val SAVINGS = Tag(3, "Savings", "#7E57C2", "Banking", true)
val COFFEE = Tag(4, "Coffee", "#A2845E", "Food", false)
val ALL_TAGS = listOf(FOOD, TRANSPORT, SAVINGS, COFFEE)

fun expense(id: Long, day: String, minor: Long, note: String, vararg tags: Tag, time: String = "12:00:00"): Expense =
    Expense(
        id = id,
        amountMinor = minor,
        currency = PHP,
        mainAmountMinor = minor,
        mainCurrency = PHP,
        exchangeRate = "1",
        rateSource = RateOrigin.Same,
        rateDate = null,
        notes = note,
        spentAt = "${day}T$time+00:00",
        spentOn = LocalDate.parse(day),
        createdAt = "${day}T$time+00:00",
        updatedAt = "${day}T$time+00:00",
        tags = tags.toList(),
        amountDisplay = "₱$minor",
        mainAmountDisplay = "₱$minor",
    )

class FakeExpenseRepository(initial: List<Expense> = emptyList()) : ExpenseRepository {
    val items = MutableStateFlow(initial)
    val queries = mutableListOf<ExpenseQuery>()
    val curves = MutableStateFlow<List<MonthCurve>>(emptyList())
    val curveCalls = mutableListOf<Pair<ExpenseQuery, LocalDate>>()
    val retags = mutableListOf<Triple<List<Long>, List<Long>, List<Long>>>()
    val bulkDeletes = mutableListOf<List<Long>>()
    var failNextBulkDelete = false
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1

    override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> = items.map { all ->
        queries += query
        val filtered = matching(all, query)
        val chunk = filtered.drop(query.page * query.pageSize).take(query.pageSize)
        Page(chunk, filtered.size.toLong(), query.page, query.pageSize)
    }

    override fun expense(id: Long): Flow<Expense> = items.map { all -> all.first { it.id == id } }

    override fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>> {
        curveCalls += query to asOf
        return curves
    }

    override fun daySummaries(query: ExpenseQuery): Flow<List<DaySummary>> = items.map { all ->
        matching(all, query)
            .groupBy { it.spentOn }
            .map { (day, rows) ->
                val (transfers, spending) = rows.partition { row -> row.tags.any { it.isTransfer } }
                DaySummary(
                    day,
                    spending.sumOf { it.mainAmountMinor },
                    spending.size,
                    transfers.size,
                    transferMinor = transfers.sumOf { it.mainAmountMinor },
                )
            }.sortedByDescending { it.date }
    }

    override suspend fun get(id: Long): Expense =
        items.value.firstOrNull { it.id == id } ?: throw DomainError.NotFound("expense $id")

    val created = mutableListOf<ExpenseDraft>()
    var refuseCreate: DomainError? = null

    override suspend fun create(draft: ExpenseDraft): Expense {
        refuseCreate?.let { throw it }
        created += draft
        val saved = expense(nextId++, draft.spentAt.toLocalDate().toString(), 0, draft.notes)
        items.update { list -> listOf(saved) + list }
        return saved
    }

    override suspend fun update(id: Long, draft: ExpenseDraft): Expense = error("not used")

    override suspend fun delete(id: Long): Expense {
        val existing = get(id)
        items.update { list -> list.filterNot { it.id == id } }
        return existing
    }

    override suspend fun restore(deleted: Expense): Expense {
        val copy = deleted.copy(id = nextId++)
        items.update { it + copy }
        return copy
    }

    override suspend fun deleteMany(ids: List<Long>): List<Expense> {
        bulkDeletes += listOf(ids)
        if (failNextBulkDelete) {
            failNextBulkDelete = false
            throw DomainError.NotFound("expense")
        }
        val existing = ids.distinct().map { get(it) }
        items.update { list -> list.filterNot { it.id in ids } }
        return existing
    }

    override suspend fun restoreMany(deleted: List<Expense>): List<Expense> {
        val copies = deleted.map { it.copy(id = nextId++) }
        items.update { it + copies }
        return copies
    }

    override suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int {
        retags += Triple(expenseIds, addTagIds, removeTagIds)
        val byId = ALL_TAGS.associateBy { it.id }
        items.update { list ->
            list.map { row ->
                if (row.id in expenseIds) {
                    val kept = row.tags.filterNot { it.id in removeTagIds }
                    row.copy(tags = (kept + addTagIds.mapNotNull { byId[it] }).distinctBy { it.id })
                } else {
                    row
                }
            }
        }
        return expenseIds.size
    }

    private fun matching(all: List<Expense>, query: ExpenseQuery): List<Expense> {
        val search = query.search?.lowercase()
        val filtered =
            all.filter { row ->
                val tagIds = row.tags.map { it.id }
                (search == null || search in row.notes.lowercase() || row.tags.any { search in it.name.lowercase() }) &&
                    (query.includeTagIds.isEmpty() || tagIds.any { it in query.includeTagIds }) &&
                    tagIds.none { it in query.excludeTagIds } &&
                    (query.range.from?.let { !row.spentOn.isBefore(it) } ?: true) &&
                    (query.range.to?.let { !row.spentOn.isAfter(it) } ?: true) &&
                    (query.amount.minMinor?.let { row.mainAmountMinor >= it } ?: true) &&
                    (query.amount.maxMinor?.let { row.mainAmountMinor <= it } ?: true) &&
                    (query.weekdays.isEmpty() || row.spentOn.dayOfWeek.value in query.weekdays)
            }
        return when (query.sort) {
            ExpenseSort.Newest -> filtered.sortedWith(
                compareByDescending<Expense> {
                    it.spentAt
                }.thenByDescending { it.id },
            )

            ExpenseSort.Oldest -> filtered.sortedWith(compareBy<Expense> { it.spentAt }.thenByDescending { it.id })

            ExpenseSort.HighestAmount -> filtered.sortedByDescending { it.mainAmountMinor }

            ExpenseSort.LowestAmount -> filtered.sortedBy { it.mainAmountMinor }
        }
    }
}

class FakeTagRepository(private val all: List<Tag> = ALL_TAGS, private val used: List<Tag> = all) : TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    override fun tags(): Flow<List<Tag>> = flowOf(all)

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(used.take(limit))

    override fun payeeUsualWindow(): Int = 20

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = error("not used")

    override suspend fun update(id: Long, draft: TagDraft): Tag = error("not used")

    override suspend fun delete(id: Long) = Unit
}

class FakePreferencesRepository(initial: Preferences = Preferences()) : PreferencesRepository {
    val prefs = MutableStateFlow(initial)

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

class FakeCurrencyRepository(var resolution: RateResolution = RateResolution.Same) : CurrencyRepository {
    val asked = mutableListOf<Pair<String, LocalDate>>()
    var gate: CompletableDeferred<Unit>? = null

    override suspend fun currencies(): List<Currency> = listOf(PHP)

    override fun mainCurrency(): Flow<Currency> = flowOf(PHP)

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long = 0

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long = 0

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution {
        asked += currencyCode to date
        gate?.await()
        return resolution
    }

    override suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate =
        ExchangeRate(rate, RateOrigin.Manual, date)

    override suspend fun refreshProvisional(): Int = 0

    override fun savedRates(): Flow<List<SavedRate>> = flowOf(emptyList())

    override fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String>,
    ): Flow<MainCurrencyChange> = emptyFlow()
}

class FakeUsuallyNextRepository(initial: List<UsualNext> = emptyList()) : UsuallyNextRepository {
    val found = MutableStateFlow(initial)
    val dismissed = mutableListOf<Pair<UsualNext, LocalDate>>()
    val days = mutableListOf<LocalDate>()
    var failing = false

    override fun predictions(today: LocalDate): Flow<List<UsualNext>> {
        days += today
        return found.map { if (failing) throw DomainError.Storage(FAILURE_DETAIL) else it }
    }

    override suspend fun dismiss(prediction: UsualNext, today: LocalDate) {
        dismissed += prediction to today
    }

    private companion object {
        const val FAILURE_DETAIL = "synthetic usually next failure"
    }
}
