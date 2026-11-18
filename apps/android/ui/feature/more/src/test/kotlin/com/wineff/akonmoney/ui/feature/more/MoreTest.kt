package com.wineff.akonmoney.ui.feature.more

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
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
import com.wineff.akonmoney.domain.preferences.ChartSelectMode
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.HomePage
import com.wineff.akonmoney.domain.preferences.Income
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.MonthlyTotalsRange
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.SwipeDelete
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import com.wineff.akonmoney.domain.preferences.ThemeMode
import com.wineff.akonmoney.domain.preferences.ThemePreset
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.more.about.AboutContent
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import com.wineff.akonmoney.ui.feature.more.income.IncomeActions
import com.wineff.akonmoney.ui.feature.more.income.IncomeContent
import com.wineff.akonmoney.ui.feature.more.income.IncomeState
import com.wineff.akonmoney.ui.feature.more.income.IncomeViewModel
import com.wineff.akonmoney.ui.feature.more.income.amountText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import com.wineff.akonmoney.ui.core.theme.ThemeMode as UiThemeMode

private const val EXPENSE_TOTAL = 2_814L

private val TAGS =
    listOf(
        Tag(0, "Daily Food", "#FF9500", "Food", false),
        Tag(3, "Coffee", "#A2845E", "Food", false),
        Tag(80, "Travel", "#5856D6", "Trips", false),
    )

private class CountingExpenses(total: Long) : ExpenseRepository {
    val total = MutableStateFlow(total)

    override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> =
        total.map { Page(emptyList(), it, query.page, query.pageSize) }

    override fun expense(id: Long): Flow<Expense> = error("not used")

    override fun daySummaries(query: ExpenseQuery): Flow<List<DaySummary>> = flowOf(emptyList())

    override suspend fun get(id: Long): Expense = error("not used")

    override suspend fun create(draft: ExpenseDraft): Expense = error("not used")

    override suspend fun update(id: Long, draft: ExpenseDraft): Expense = error("not used")

    override suspend fun delete(id: Long): Expense = error("not used")

    override suspend fun restore(deleted: Expense): Expense = error("not used")

    override suspend fun deleteMany(ids: List<Long>): List<Expense> = error("not used")

    override suspend fun restoreMany(deleted: List<Expense>): List<Expense> = error("not used")

    override suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int = 0
}

private class FixedTags(private val all: List<Tag>) : TagRepository {
    override fun tags(): Flow<List<Tag>> = flowOf(all)

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(all.take(limit))

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = error("not used")

    override suspend fun update(id: Long, draft: TagDraft): Tag = error("not used")

    override suspend fun delete(id: Long) = Unit
}

private class FixedPreferences(private val value: Preferences) : PreferencesRepository {
    val incomes = mutableListOf<Income>()

    override fun preferences(): Flow<Preferences> = flowOf(value)

    override fun entries(): Flow<List<AppStateEntry>> = flowOf(emptyList())

    override suspend fun setThemeMode(mode: ThemeMode) = Unit

    override suspend fun setThemePreset(preset: ThemePreset) = Unit

    override suspend fun setPureBlack(enabled: Boolean) = Unit

    override suspend fun setDynamicColor(enabled: Boolean) = Unit

    override suspend fun setHomeStartPage(page: HomePage) = Unit

    override suspend fun setHistoryStartPage(page: HistoryPage) = Unit

    override suspend fun setInsightsGroupBy(groupBy: GroupBy) = Unit

    override suspend fun setInsightsPeriod(period: InsightsPeriod) = Unit

    override suspend fun setShowTransactionIds(enabled: Boolean) = Unit

    override suspend fun setModifiableTagIds(enabled: Boolean) = Unit

    override suspend fun setCategories(categories: List<String>) = Unit

    override suspend fun setTagOrder(tagIds: List<Long>) = Unit

    override suspend fun setIncome(income: Income) {
        incomes += income
    }

    override suspend fun setOnlineRates(enabled: Boolean) = Unit

    override suspend fun setAddSheetCurrencies(codes: List<String>) = Unit

    override suspend fun setHomeStartLastViewed() = Unit

    override suspend fun setHomeLastPage(page: HomePage) = Unit

    override suspend fun setHistoryStartLastViewed() = Unit

    override suspend fun setHistoryLastPage(page: HistoryPage) = Unit

    override suspend fun setUnusualDayFactor(factor: Double) = Unit

    override suspend fun setUnusualDayMax(maxPerMonth: Int) = Unit

    override suspend fun setWeekStart(weekStart: WeekStart) = Unit

    override suspend fun setMostUsedTagCount(count: Int) = Unit

    override suspend fun setSwipeDelete(swipe: SwipeDelete) = Unit

    override suspend fun setInsightsMonthlyRange(range: MonthlyTotalsRange) = Unit

    override suspend fun setRowStyle(style: RowStyle) = Unit

    override suspend fun setTagIconsMode(mode: TagIconsMode) = Unit

    override suspend fun setChartSelectMode(value: ChartSelectMode) = Unit

    override suspend fun setRecentColors(colors: List<String>) = Unit

    override suspend fun setRepeatLabel(value: RepeatLabel) = Unit

    override suspend fun setEmptyNoteMode(mode: EmptyNoteMode) = Unit

    override suspend fun setEmptyNoteText(text: String) = Unit

    override suspend fun setHistoryGroup(group: HistoryGroup) = Unit

    override suspend fun setHeaderTapFilter(enabled: Boolean) = Unit

    override suspend fun setTagIcon(tagId: Long, icon: String?) = Unit
}

private class PesoCurrency : CurrencyRepository {
    override suspend fun currencies(): List<Currency> = listOf(PESO)

    override fun mainCurrency(): Flow<Currency> = flowOf(PESO)

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long = 0

    override suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution = RateResolution.Same

    override suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate =
        ExchangeRate(rate, RateOrigin.Manual, date)

    override suspend fun refreshProvisional(): Int = 0

    override fun savedRates(): Flow<List<SavedRate>> = flowOf(emptyList())

    override fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String>,
    ): Flow<MainCurrencyChange> = emptyFlow()
}

private val PESO = Currency("PHP", "₱", 2, true)

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w360dp-h740dp-xhdpi")
class MoreTest {
    private val dispatcher = UnconfinedTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `counts expenses, tags and categories including ones only found on tags`() = runTest(dispatcher) {
        val expenses = CountingExpenses(EXPENSE_TOTAL)
        val viewModel =
            MoreViewModel(
                expenses,
                FixedTags(TAGS),
                FixedPreferences(Preferences(categories = listOf("Food", "Bills"))),
            )
        backgroundScope.launch { viewModel.state.collect {} }

        val state = viewModel.state.value
        assertFalse(state.loading)
        assertEquals(EXPENSE_TOTAL, state.expenseCount)
        assertEquals(3, state.tagCount)
        assertEquals(3, state.categoryCount)

        expenses.total.value = EXPENSE_TOTAL + 1
        assertEquals(EXPENSE_TOTAL + 1, viewModel.state.value.expenseCount)
    }

    @Test
    fun `unfinished rows open the coming soon notice`() = runTest(dispatcher) {
        val viewModel = MoreViewModel(CountingExpenses(0), FixedTags(TAGS), FixedPreferences(Preferences()))
        backgroundScope.launch { viewModel.state.collect {} }

        viewModel.showComingSoon(MoreItem.Backup)
        assertEquals(MoreItem.Backup, viewModel.state.value.comingSoon)
        viewModel.dismiss()
        assertNull(viewModel.state.value.comingSoon)
    }

    @Test
    fun moreScreen() {
        captureRoboImage("src/test/screenshots/t046-more.png") {
            AkonTheme(themeMode = UiThemeMode.Dark) {
                MoreContent(
                    state = MoreState(loading = false, expenseCount = EXPENSE_TOTAL, tagCount = 48, categoryCount = 9),
                    actions = MoreActions(),
                    versionName = "1.0.0",
                    showGallery = false,
                )
            }
        }
    }

    @Test
    fun `income loads the saved strings and saves each edit like the old dashboard`() = runTest(dispatcher) {
        val preferences = FixedPreferences(Preferences(income = Income("25000", "")))
        val viewModel = IncomeViewModel(preferences, PesoCurrency())
        backgroundScope.launch { viewModel.state.collect {} }

        assertEquals(IncomeState(false, "₱", "25000", ""), viewModel.state.value)
        viewModel.setNow("30,000.5.0x")
        assertEquals("30000.50", viewModel.state.value.now)
        viewModel.setBefore("25000")
        assertEquals(listOf(Income("25000", "30000.50")), preferences.incomes)
    }

    @Test
    fun `income text keeps digits and one decimal point`() {
        assertEquals("1234.56", amountText("₱1,234.56"))
        assertEquals("1.23", amountText("1.2.3"))
        assertEquals("", amountText("abc"))
        assertEquals("123456789012345", amountText("1234567890123456789"))
    }

    @Test
    fun incomeScreen() {
        captureRoboImage("src/test/screenshots/t047-income.png") {
            AkonTheme(themeMode = UiThemeMode.Dark) {
                IncomeContent(IncomeState(false, "₱", "25000", "30000"), IncomeActions())
            }
        }
    }

    @Test
    fun aboutScreen() {
        captureRoboImage("src/test/screenshots/t047-about.png") {
            AkonTheme(themeMode = UiThemeMode.Dark) {
                AboutContent(AboutVersion("1.0.0-next", 1_000_000), onBack = {})
            }
        }
    }
}
