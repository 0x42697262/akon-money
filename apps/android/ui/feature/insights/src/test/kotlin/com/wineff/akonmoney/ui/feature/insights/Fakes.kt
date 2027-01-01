package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.MainCurrencyChange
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
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.CategorySeries
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.DrillPart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.ReportPreviews
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.LocalDate

val PHP = Currency("PHP", "₱", 2, onlineRates = true)

val CENTAVO_TIERS =
    listOf(
        SpendingTier("Micro", null, 2_000),
        SpendingTier("Small", 2_001, 10_000),
        SpendingTier("Medium", 10_001, 50_000),
        SpendingTier("Large", 50_001, 100_000),
        SpendingTier("Major", 100_001, 500_000),
        SpendingTier("Massive", 500_001, null),
    )

data class OverviewCall(val from: LocalDate, val to: LocalDate, val groupBy: GroupBy)

data class DrillCall(val filter: DrillFilter, val from: LocalDate, val to: LocalDate)

class FakeReportRepository(
    var overviewOf: (OverviewCall) -> Overview = { sampleOverview(it.from, it.to) },
    var reportOf: (DateRange) -> AnalyticsReport = { sampleReport() },
    var drillOf: (DrillCall) -> DrillDown = { sampleDrill(it.from, it.to) },
    var windowTotalFor: (DrillCall, DrillDown) -> Long = { _, drill -> windowTotalOf(drill) },
) : ReportRepository {
    val overviews = mutableListOf<OverviewCall>()
    val ranges = mutableListOf<DateRange>()
    val drills = mutableListOf<DrillCall>()
    val firstSpent = MutableStateFlow<LocalDate?>(null)
    val tierExponents = mutableListOf<Int>()

    override fun spendingTiers(exponent: Int): Flow<List<SpendingTier>> {
        tierExponents += exponent
        return flowOf(CENTAVO_TIERS)
    }

    override fun firstSpentOn(): Flow<LocalDate?> = firstSpent

    override fun monthPace(today: LocalDate): Flow<MonthPace> = emptyFlow()

    override fun overview(from: LocalDate, to: LocalDate, today: LocalDate, groupBy: GroupBy): Flow<Overview> {
        val call = OverviewCall(from, to, groupBy)
        overviews += call
        return flowOf(overviewOf(call))
    }

    override fun overview(ranges: List<DateRange>, today: LocalDate, groupBy: GroupBy): Flow<Overview> = combine(
        ranges.map { overview(checkNotNull(it.from), checkNotNull(it.to), today, groupBy) },
    ) { parts -> parts.singleOrNull() ?: mergeOverviews(parts.toList()) }

    override fun analyzeSpending(ranges: List<DateRange>): Flow<AnalyticsReport> =
        combine(ranges.map { analyzeSpending(it) }) { parts -> parts.singleOrNull() ?: mergeReports(parts.toList()) }

    override fun drillDown(parts: List<DrillPart>, today: LocalDate): Flow<DrillDown> =
        combine(parts.map { drillDown(it.filter, it.from, it.to, today) }) { drills ->
            val windowTotals = parts.zip(drills) { part, drill ->
                windowTotalFor(DrillCall(part.filter, part.from, part.to), drill)
            }
            mergeDrills(drills.toList(), windowTotals, drills.last())
        }

    override fun analyze(range: DateRange): Flow<AnalyticsReport> = emptyFlow()

    override fun categorySeries(name: String, range: DateRange): Flow<CategorySeries> = emptyFlow()

    override fun analyzeSpending(range: DateRange): Flow<AnalyticsReport> {
        ranges += range
        return flowOf(reportOf(range))
    }

    override fun drillDown(filter: DrillFilter, from: LocalDate, to: LocalDate, today: LocalDate): Flow<DrillDown> {
        val call = DrillCall(filter, from, to)
        drills += call
        return flowOf(drillOf(call))
    }
}

class FakeTagRepository(initial: List<Tag> = SAMPLE_TAGS) : TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    val items = MutableStateFlow(initial)
    val failure = FailureSwitch(failing = false)

    override fun tags(): Flow<List<Tag>> = failure.guard(items)

    override fun mostUsed(limit: Int): Flow<List<Tag>> = items.map { it.take(limit) }

    override fun payeeUsualWindow(): Int = 20

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = throw UnsupportedOperationException()

    override suspend fun update(id: Long, draft: TagDraft): Tag = throw UnsupportedOperationException()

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

class FakeCurrencyRepository(main: Currency = PHP) : CurrencyRepository {
    val main = MutableStateFlow(main)
    val saved = MutableStateFlow<List<SavedRate>>(emptyList())
    val requested = mutableListOf<String>()
    var change: (String) -> Flow<MainCurrencyChange> = { flowOf() }
    var refreshes = 0
    var evaluate: (String, String) -> Long = { _, _ -> throw UnsupportedOperationException() }

    override suspend fun currencies(): List<Currency> = listOf(PHP)

    override fun mainCurrency(): Flow<Currency> = main

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long = 0

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long =
        evaluate(expression, currencyCode)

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

class FakeIncomeRepository(
    initial: IncomeSteps = IncomeSteps(),
    result: LifestyleInflation = LifestyleInflation.NeedsIncome,
) : IncomeRepository {
    val steps = MutableStateFlow(initial)
    val result = MutableStateFlow(result)
    val saved = mutableListOf<List<IncomeStep>>()
    val asOf = mutableListOf<LocalDate>()

    override fun incomeSteps(): Flow<IncomeSteps> = steps

    override suspend fun setIncomeSteps(steps: List<IncomeStep>) {
        saved += steps
        this.steps.value = IncomeSteps(steps, saved = true)
    }

    override fun lifestyleInflation(asOf: LocalDate): Flow<LifestyleInflation> {
        this.asOf += asOf
        return result
    }
}

val EMPTY_PROJECTION =
    ProjectionData(
        method = ProjectionMethod.Weighted,
        recorded = emptyList(),
        transactionCount = 0,
        report = ProjectionReport(ProjectionMethod.Weighted, emptyList(), emptyList(), null, 0L, 0.0, emptyList()),
        yearEnd = null,
    )

class FakeProjectionRepository(initial: ProjectionData = EMPTY_PROJECTION) : ProjectionRepository {
    val data = MutableStateFlow(initial)
    val methods = mutableListOf<ProjectionMethod>()
    val saved = mutableListOf<StoredProjection>()

    override fun projection(): Flow<ProjectionData> = data

    override suspend fun setMethod(method: ProjectionMethod) {
        methods += method
        data.value = data.value.copy(method = method, report = data.value.report.copy(method = method))
    }

    override suspend fun record(entry: StoredProjection) {
        saved += entry
        val kept = data.value.recorded.filterNot { it.targetMonth == entry.targetMonth && it.method == entry.method }
        data.value = data.value.copy(recorded = kept + entry)
    }
}

data class CompareCall(val tagIds: List<Long>, val range: DateRange)

class FakeCompareRepository(
    initial: CompareSelection = CompareSelection(),
    var comparisonOf: (CompareCall) -> TagComparison = { TagComparison.EMPTY },
) : CompareRepository {
    val saved = MutableStateFlow(initial)
    val calls = mutableListOf<CompareCall>()

    override fun selection(): Flow<CompareSelection> = saved

    override fun compare(tagIds: List<Long>, range: DateRange): Flow<TagComparison> {
        val call = CompareCall(tagIds, range)
        calls += call
        return flowOf(comparisonOf(call))
    }

    override suspend fun setTagIds(tagIds: List<Long>) = saved.update { it.copy(tagIds = tagIds) }

    override suspend fun setPeriod(period: InsightsPeriod) = saved.update { it.copy(period = period) }
}

class FakeUnusualRepository(
    var reportOf: (DateRange) -> UnusualSpending = {
        UnusualSpending.EMPTY
    },
) : UnusualRepository {
    val ranges = mutableListOf<DateRange>()
    val changes = MutableStateFlow(0)

    override fun report(range: DateRange): Flow<UnusualSpending> {
        ranges += range
        return changes.map { reportOf(range) }
    }
}

class FakeReportPreviewRepository(
    private val projection: ProjectionRepository,
    private val unusual: UnusualRepository,
) : ReportPreviewRepository {
    var collections = 0

    override fun previews(): Flow<ReportPreviews> = flow {
        collections += 1
        emitAll(combine(projection.projection(), unusual.report(DateRange()), ::ReportPreviews))
    }
}

data class MomentumCall(val range: DateRange, val options: MomentumOptions)

class FakeMomentumRepository(var reportOf: (MomentumCall) -> MomentumReport) : MomentumRepository {
    val calls = mutableListOf<MomentumCall>()
    val changes = MutableStateFlow(0)
    val failure = FailureSwitch(failing = false)
    var silent = false

    override fun report(range: DateRange, options: MomentumOptions): Flow<MomentumReport> {
        val call = MomentumCall(range, options)
        calls += call
        if (silent) return flow { awaitCancellation() }
        return failure.guard(changes.map { reportOf(call) })
    }
}

data class ImpulseCall(val range: DateRange, val options: ImpulseOptions)

class FakeImpulseRepository(var reportOf: (ImpulseCall) -> ImpulseReport) : ImpulseRepository {
    val calls = mutableListOf<ImpulseCall>()
    val changes = MutableStateFlow(0)
    val failure = FailureSwitch(failing = false)
    var silent = false

    override fun report(range: DateRange, options: ImpulseOptions): Flow<ImpulseReport> {
        val call = ImpulseCall(range, options)
        calls += call
        if (silent) return flow { awaitCancellation() }
        return failure.guard(changes.map { reportOf(call) })
    }
}
