package com.wineff.akonmoney.ui.feature.editor

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

val PHP = Currency("PHP", "₱", 2, true)
val USD = Currency("USD", "$", 2, true)
val AED = Currency("AED", "AED", 2, false)
val FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
val TRANSPORT = Tag(2, "Transport", "#30B0C7", "Other", false)
val COFFEE = Tag(3, "Coffee", "#A2845E", "Food", false)

fun expense(
    id: Long,
    minor: Long,
    note: String,
    vararg tags: Tag,
    currency: Currency = PHP,
    spentAt: String = "2026-11-14T08:05:00Z",
): Expense = Expense(
    id = id,
    amountMinor = minor,
    currency = currency,
    mainAmountMinor = minor,
    mainCurrency = PHP,
    exchangeRate = "1",
    rateSource = RateOrigin.Same,
    rateDate = null,
    notes = note,
    spentAt = spentAt,
    spentOn = LocalDate.parse(spentAt.take(DATE_LENGTH)),
    createdAt = "2026-11-14T08:06:00Z",
    updatedAt = "2026-11-14T08:10:00Z",
    tags = tags.toList(),
    amountDisplay = "₱$minor",
    mainAmountDisplay = "₱$minor",
)

private const val DATE_LENGTH = 10

class FakeExpenseRepository(initial: List<Expense> = emptyList()) : ExpenseRepository {
    val items = MutableStateFlow(initial)
    val created = mutableListOf<ExpenseDraft>()
    val updated = mutableListOf<Pair<Long, ExpenseDraft>>()
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1

    override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> = items.map { all ->
        val sorted = all.sortedByDescending { it.spentAt }
        Page(sorted.take(query.pageSize), sorted.size.toLong(), query.page, query.pageSize)
    }

    override fun expense(id: Long): Flow<Expense> = items.map { all -> all.first { it.id == id } }

    override fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>> = flowOf(emptyList())

    override fun daySummaries(query: ExpenseQuery): Flow<List<DaySummary>> = flowOf(emptyList())

    override suspend fun get(id: Long): Expense =
        items.value.firstOrNull { it.id == id } ?: throw DomainError.NotFound("expense $id")

    override suspend fun create(draft: ExpenseDraft): Expense {
        created += draft
        val saved = expense(nextId++, 0, draft.notes)
        items.update { it + saved }
        return saved
    }

    override suspend fun update(id: Long, draft: ExpenseDraft): Expense {
        updated += id to draft
        return get(id).copy(notes = draft.notes)
    }

    override suspend fun delete(id: Long): Expense {
        val existing = get(id)
        items.update { list -> list.filterNot { it.id == id } }
        return existing
    }

    override suspend fun restore(deleted: Expense): Expense = deleted.copy(id = nextId++).also { copy ->
        items.update { it + copy }
    }

    override suspend fun deleteMany(ids: List<Long>): List<Expense> = ids.map { delete(it) }

    override suspend fun restoreMany(deleted: List<Expense>): List<Expense> = deleted.map { restore(it) }

    override suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int = 0
}

class FakeTagRepository(
    private val all: List<Tag> = listOf(FOOD, TRANSPORT, COFFEE),
    private val used: List<Tag> = all,
    var suggestions: Map<String, List<TagSuggestion>> = emptyMap(),
) : TagRepository {
    val asked = mutableListOf<TagQuery>()

    override fun tags(): Flow<List<Tag>> = flowOf(all)

    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> {
        asked += query
        return suggestions[query.note].orEmpty().take(limit)
    }

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(used.take(limit))

    override fun payeeUsualWindow(): Int = 20

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = error("not used")

    override suspend fun update(id: Long, draft: TagDraft): Tag = error("not used")

    override suspend fun delete(id: Long) = Unit
}

data class ConvertCall(val amountMinor: Long, val fromCode: String, val rate: String, val toCode: String)

private const val FAKE_EXPONENT = 2

private val CORE_RATE = Regex("""[0-9.]+""")

private fun coreRate(rate: String): String =
    rate.trim().takeIf { CORE_RATE.matches(it) && it.toBigDecimalOrNull()?.signum() == 1 }
        ?: throw DomainError.Validation(ErrorCode.RateInvalid, "exchange rate must be a positive number like 63.81")

fun convertLikeTheCore(call: ConvertCall): Long = BigDecimal
    .valueOf(call.amountMinor, FAKE_EXPONENT)
    .multiply(BigDecimal(coreRate(call.rate)))
    .setScale(FAKE_EXPONENT, RoundingMode.HALF_UP)
    .unscaledValue()
    .toLong()
    .takeIf { it > 0 }
    ?: throw DomainError.Validation(ErrorCode.ConversionRoundsToZero, "converted amount rounds to zero")

class FakeCurrencyRepository(
    private val rates: Map<String, RateResolution> = emptyMap(),
    private val main: Currency = PHP,
) : CurrencyRepository {
    val manualRates = mutableListOf<Triple<String, LocalDate, String>>()
    val conversions = mutableListOf<ConvertCall>()
    var convert: (ConvertCall) -> Long = ::convertLikeTheCore

    override suspend fun currencies(): List<Currency> = listOf(PHP, USD, AED)

    override fun mainCurrency(): Flow<Currency> = flowOf(main)

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long {
        val value = ExpressionEvaluator(expression).evaluate()
        return value.setScale(2, RoundingMode.HALF_UP).unscaledValue().toLong()
    }

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long {
        val call = ConvertCall(amountMinor, fromCode, rate, toCode)
        conversions += call
        return convert(call)
    }

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution =
        if (currencyCode == main.code) RateResolution.Same else rates[currencyCode] ?: RateResolution.Same

    override suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate {
        coreRate(rate)
        manualRates += Triple(currencyCode, date, rate)
        return ExchangeRate(rate, RateOrigin.Manual, date)
    }

    override suspend fun refreshProvisional(): Int = 0

    override fun savedRates(): Flow<List<SavedRate>> = flowOf(emptyList())

    override fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String>,
    ): Flow<MainCurrencyChange> = emptyFlow()
}

private class ExpressionEvaluator(text: String) {
    private val chars =
        text
            .replace('×', '*')
            .replace('÷', '/')
            .replace('−', '-')
            .filterNot { it.isWhitespace() }
    private var index = 0

    fun evaluate(): BigDecimal {
        if (chars.isEmpty()) throw DomainError.Validation(ErrorCode.AmountInvalid, "empty")
        val value = sum()
        if (index != chars.length) throw DomainError.Validation(ErrorCode.AmountInvalid, "unexpected ${chars[index]}")
        return value
    }

    private fun sum(): BigDecimal {
        var value = product()
        while (index < chars.length && chars[index] in "+-") {
            val op = chars[index++]
            val right = product()
            value = if (op == '+') value + right else value - right
        }
        return value
    }

    private fun product(): BigDecimal {
        var value = factor()
        while (index < chars.length && chars[index] in "*/") {
            val op = chars[index++]
            val right = factor()
            value = if (op == '*') value * right else value.divide(right, SCALE, RoundingMode.HALF_UP)
        }
        return value
    }

    private fun factor(): BigDecimal {
        if (index >= chars.length) throw DomainError.Validation(ErrorCode.AmountInvalid, "incomplete")
        if (chars[index] == '(') {
            index++
            val inner = sum()
            if (index >= chars.length || chars[index] != ')') {
                throw DomainError.Validation(ErrorCode.AmountInvalid, "unbalanced")
            }
            index++
            return inner
        }
        val start = index
        while (index < chars.length && (chars[index].isDigit() || chars[index] == '.')) index++
        return chars.substring(start, index).toBigDecimalOrNull()
            ?: throw DomainError.Validation(ErrorCode.AmountInvalid, "number")
    }

    private companion object {
        const val SCALE = 10
    }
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
