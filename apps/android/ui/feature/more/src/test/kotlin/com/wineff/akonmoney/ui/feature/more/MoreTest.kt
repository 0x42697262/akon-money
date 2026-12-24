package com.wineff.akonmoney.ui.feature.more

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.UndatedExpense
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
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.theme.AkonTheme
import com.wineff.akonmoney.ui.feature.more.about.AboutContent
import com.wineff.akonmoney.ui.feature.more.about.AboutVersion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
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

    override fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>> = flowOf(emptyList())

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

private class CountingUndated(count: Int = 0) : DateRepairRepository {
    val rows = MutableStateFlow(List(count) { undated(it.toLong()) })

    override fun expensesNeedingDate(): Flow<List<UndatedExpense>> = rows

    override suspend fun setDate(id: Long, date: LocalDate) = Unit
}

private fun undated(id: Long) = UndatedExpense(id, "₱1.00", Currency("PHP", "₱", 2, true), "", "+12026-07-08", listOf())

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

    override suspend fun setIncome(income: Income) = Unit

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

    override suspend fun setBreakdownGroupBy(groupBy: GroupBy) = Unit

    override suspend fun setRecentColors(colors: List<String>) = Unit

    override suspend fun setMomentumSettings(settings: MomentumSettings) = Unit

    override suspend fun setImpulseSettings(settings: ImpulseSettings) = Unit

    override suspend fun setScenariosSettings(settings: ScenariosSettings) = Unit

    override suspend fun resetInsightsFilter() = Unit

    override suspend fun resetTagIcons() = Unit

    override suspend fun setRepeatLabel(value: RepeatLabel) = Unit

    override suspend fun setEmptyNoteMode(mode: EmptyNoteMode) = Unit

    override suspend fun setEmptyNoteText(text: String) = Unit

    override suspend fun setHistoryGroup(group: HistoryGroup) = Unit

    override suspend fun setHeaderTapFilter(enabled: Boolean) = Unit

    override suspend fun setTagIcon(tagId: Long, icon: String?) = Unit
}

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
    fun `a core error keeps the menu and retry loads the counts again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FixedTags(TAGS)
        val tags =
            object : TagRepository by fake {
                override fun tags(): Flow<List<Tag>> = failure.guard(fake.tags())
            }
        val viewModel =
            MoreViewModel(CountingExpenses(EXPENSE_TOTAL), tags, FixedPreferences(Preferences()), CountingUndated())
        backgroundScope.launch { viewModel.state.collect {} }
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        assertEquals(LoadState.Content, viewModel.state.value.load)
        assertEquals(EXPENSE_TOTAL, viewModel.state.value.expenseCount)
    }

    @Test
    fun `counts expenses, tags and categories including ones only found on tags`() = runTest(dispatcher) {
        val expenses = CountingExpenses(EXPENSE_TOTAL)
        val viewModel =
            MoreViewModel(
                expenses,
                FixedTags(TAGS),
                FixedPreferences(Preferences(categories = listOf("Food", "Bills"))),
                CountingUndated(),
            )
        backgroundScope.launch { viewModel.state.collect {} }

        val state = viewModel.state.value
        assertEquals(LoadState.Content, state.load)
        assertEquals(EXPENSE_TOTAL, state.expenseCount)
        assertEquals(3, state.tagCount)
        assertEquals(3, state.categoryCount)

        expenses.total.value = EXPENSE_TOTAL + 1
        assertEquals(EXPENSE_TOTAL + 1, viewModel.state.value.expenseCount)
    }

    @Test
    fun `counts the expenses that need a date and follows the repairs`() = runTest(dispatcher) {
        val undated = CountingUndated(2)
        val viewModel =
            MoreViewModel(CountingExpenses(EXPENSE_TOTAL), FixedTags(TAGS), FixedPreferences(Preferences()), undated)
        backgroundScope.launch { viewModel.state.collect {} }

        assertEquals(2, viewModel.state.value.undatedCount)
        undated.rows.value = undated.rows.value.drop(1)
        assertEquals(1, viewModel.state.value.undatedCount)
    }

    @Test
    fun `unfinished rows open the coming soon notice`() = runTest(dispatcher) {
        val viewModel =
            MoreViewModel(CountingExpenses(0), FixedTags(TAGS), FixedPreferences(Preferences()), CountingUndated())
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
                    state = MoreState(
                        load = LoadState.Content,
                        expenseCount = EXPENSE_TOTAL,
                        tagCount = 48,
                        categoryCount = 9,
                    ),
                    actions = MoreActions(),
                    versionName = "1.0.0",
                    showGallery = false,
                )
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
