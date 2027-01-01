package com.wineff.akonmoney

import com.wineff.akonmoney.domain.currency.ProvisionalRateRefresher
import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportRequest
import com.wineff.akonmoney.domain.model.CsvExportSummary
import com.wineff.akonmoney.domain.model.CsvImportResult
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.DbStats
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.FileLocation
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
import com.wineff.akonmoney.domain.model.UndatedExpense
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
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.CategorySeries
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.DrillPart
import com.wineff.akonmoney.domain.report.GoalTimeline
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.ImpulseOptions
import com.wineff.akonmoney.domain.report.ImpulseReport
import com.wineff.akonmoney.domain.report.ImpulseRules
import com.wineff.akonmoney.domain.report.ImpulseTrend
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MomentumRules
import com.wineff.akonmoney.domain.report.MomentumVerdict
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ProjectionReport
import com.wineff.akonmoney.domain.report.ReportPreviews
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioBaseline
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioProposal
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRuleKind
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.UnusualSpending
import com.wineff.akonmoney.domain.repository.BackupRepository
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CsvExportRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.DateRepairRepository
import com.wineff.akonmoney.domain.repository.DebugLogInfo
import com.wineff.akonmoney.domain.repository.DebugLogRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.ImpulseRepository
import com.wineff.akonmoney.domain.repository.IncomeRepository
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.domain.repository.MomentumRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.ProjectionRepository
import com.wineff.akonmoney.domain.repository.ReportPreviewRepository
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.domain.repository.ScenariosRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UnusualRepository
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.domain.scan.ScanImages
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

private const val DAYS_OF_DATA = 60
private const val ROWS_PER_DAY = 2
private const val BASE_MINOR = 10_000L
private const val STEP_MINOR = 137L
private const val NOON = 12
private const val MORNING = 8
private const val PACE_DAY = 14
private const val PACE_DAYS = 30
private const val PACE_SPENT_MINOR = 1_842_000L

val PHP = Currency("PHP", "₱", 2, true)
val FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
val TRANSPORT = Tag(2, "Transport", "#30B0C7", "Other", false)
val SAVINGS = Tag(3, "Savings", "#7E57C2", "Banking", true)
val ALL_TAGS = listOf(FOOD, TRANSPORT, SAVINGS)

fun expense(id: Long, day: LocalDate, minor: Long, note: String, tag: Tag, hour: Int): Expense {
    val at = "${day}T%02d:00:00+00:00".format(hour)
    return Expense(
        id = id,
        amountMinor = minor,
        currency = PHP,
        mainAmountMinor = minor,
        mainCurrency = PHP,
        exchangeRate = "1",
        rateSource = RateOrigin.Same,
        rateDate = null,
        notes = note,
        spentAt = at,
        spentOn = day,
        createdAt = at,
        updatedAt = at,
        tags = listOf(tag),
        amountDisplay = "₱$minor",
        mainAmountDisplay = "₱$minor",
    )
}

fun sampleExpenses(today: LocalDate): List<Expense> = (0 until DAYS_OF_DATA).flatMap { back ->
    val day = today.minusDays(back.toLong())
    (0 until ROWS_PER_DAY).map { slot ->
        val id = (back * ROWS_PER_DAY + slot + 1).toLong()
        val tag = if (slot == 0) FOOD else TRANSPORT
        expense(id, day, BASE_MINOR + id * STEP_MINOR, "Row $id", tag, if (slot == 0) NOON else MORNING)
    }
}

class FakeContainer(today: LocalDate = LocalDate.now()) : AppContainer {
    override val expenses = FakeExpenseRepository(sampleExpenses(today))
    override val dateRepair: DateRepairRepository = FakeDateRepairRepository()
    override val tags: TagRepository = FakeTagRepository()
    override val usuallyNext: UsuallyNextRepository =
        object : UsuallyNextRepository {
            override fun predictions(today: LocalDate): Flow<List<UsualNext>> = flowOf(emptyList())

            override suspend fun dismiss(prediction: UsualNext, today: LocalDate) = Unit
        }
    override val reports: ReportRepository = FakeReportRepository()
    override val currency: CurrencyRepository = FakeCurrencyRepository()
    override val preferences = FakePreferencesRepository()
    override val income: IncomeRepository = FakeIncomeRepository()
    override val projection: ProjectionRepository = FakeProjectionRepository()
    override val compare: CompareRepository = FakeCompareRepository()
    override val unusual: UnusualRepository = FakeUnusualRepository()
    override val momentum: MomentumRepository = FakeMomentumRepository()
    override val impulse: ImpulseRepository = FakeImpulseRepository()
    override val scenarios: ScenariosRepository = FakeScenariosRepository()
    override val previews: ReportPreviewRepository = FakeReportPreviewRepository(projection, unusual)
    override val backup: BackupRepository = FakeBackupRepository()
    override val csvExport: CsvExportRepository = FakeCsvExportRepository()
    override val debugLog: DebugLogRepository = FakeDebugLog()
    override val sync: FakeSyncRepository = FakeSyncRepository()
    override val rateRefresher: ProvisionalRateRefresher =
        ProvisionalRateRefresher(
            refresh = { 0 },
            scope = CoroutineScope(Dispatchers.Unconfined),
            now = { 0L },
            onFailure = {},
        )
    override val clock: Clock = Clock.systemDefaultZone()
    override val scans: ScanRepository = FakeScanRepository()
    override val scanImages: ScanImages = FakeScanImages()
    override val scanSettings: ScanSettingsRepository = FakeScanSettings()
    override val scanSession: ScanSession =
        ScanSession(
            scanImages,
            scans,
            scanSettings,
            { "PHP" },
            NoScanNotifications,
            CoroutineScope(Dispatchers.Unconfined),
        ) { 0L }
}

class FakeDateRepairRepository : DateRepairRepository {
    override fun expensesNeedingDate(): Flow<List<UndatedExpense>> = flowOf(emptyList())

    override suspend fun setDate(id: Long, date: LocalDate) = Unit
}

class FakeUnusualRepository : UnusualRepository {
    override fun report(range: DateRange): Flow<UnusualSpending> = flowOf(UnusualSpending.EMPTY)
}

class FakeMomentumRepository : MomentumRepository {
    override fun report(range: DateRange, options: MomentumOptions): Flow<MomentumReport> = flowOf(
        MomentumReport(
            rules = MomentumRules(200_000L, 10.0, 1.15, 0.85, 4, 7),
            verdict = MomentumVerdict.NotEnough,
            averageRatio = 0.0,
            changePct = 0.0,
            thresholdMinor = 0L,
            autoThresholdMinor = 0L,
            normalWeekMinor = 0L,
            normalDayMinor = 0L,
            transactionCount = 0,
            countedCount = 0,
            stillCountingCount = 0,
            events = emptyList(),
            bins = emptyList(),
            byCategory = emptyList(),
        ),
    )
}

class FakeImpulseRepository : ImpulseRepository {
    override fun report(range: DateRange, options: ImpulseOptions): Flow<ImpulseReport> = flowOf(
        ImpulseReport(
            rules = ImpulseRules(35.0, 5_000L, 5_000L, 100_000L, 10_000L, 1.0, listOf(6, 12, 18)),
            thresholdMinor = 10_000L,
            autoThresholdMinor = 10_000L,
            tagIds = emptyList(),
            defaultTagIds = emptyList(),
            usesDefaultTags = true,
            historyCount = 0,
            transactionCount = 0,
            current = null,
            previous = null,
            trend = ImpulseTrend.NoEarlier,
            trendDeltaPts = 0.0,
            trendPoints = 0,
            averageMinor = 0L,
            topTags = emptyList(),
            months = emptyList(),
            weekdays = emptyList(),
            heat = emptyList(),
            periodCount = 0,
            periodTotalMinor = 0L,
            untimedCount = 0,
        ),
    )
}

class FakeScenariosRepository : ScenariosRepository {
    private val rules =
        ScenarioRules(
            windowMonths = 6,
            trimCount = 3,
            trimCutPct = 50,
            pausePresetMonths = 3,
            pauseMinMonths = 1,
            pauseMaxMonths = 12,
            largeFloorMinor = 200_000L,
            solverMaxCutPct = 50,
            growthDefaultBp = 600,
            growthMaxBp = 1_200,
            growthStepBp = 50,
            chartYears = listOf(5, 10, 20),
            chartYearsDefault = 10,
            cutStepPct = 5,
            quickCutsPct = listOf(10, 25, 50, 100),
            capStepMinor = 10_000L,
            capSliderPct = 120,
            defaultCutPct = 25,
            defaultPauseMonths = 2,
        )
    private val saved = MutableStateFlow<List<SavedScenario>>(emptyList())

    override fun report(): Flow<ScenariosReport> = flowOf(
        ScenariosReport(rules, ScenarioBaseline(2, emptyList(), 0L), 0L, emptyList(), 0, emptyList()),
    )

    override fun saved(): Flow<List<SavedScenario>> = saved

    override suspend fun replaceSaved(scenarios: List<SavedScenario>) {
        saved.value = scenarios
    }

    override suspend fun apply(
        baseline: ScenarioBaseline,
        rules: List<ScenarioRule>,
        growthBasisPoints: Int,
        years: Int,
    ): ScenarioImpact = ScenarioImpact(0L, 0L, 0L, 0L, 0.0, emptyList(), emptyList())

    override suspend fun solve(baseline: ScenarioBaseline, targetMinor: Long, leaveBills: Boolean): ScenarioProposal =
        ScenarioProposal(emptyList(), targetMinor, 0L)

    override suspend fun goal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): GoalTimeline? = null

    override suspend fun rule(tag: String, edit: ScenarioEdit, exponent: Int): ScenarioRule =
        ScenarioRule(tag, ScenarioRuleKind.Multiplier, 1.0)

    override suspend fun limit(text: String, currencyCode: String): Long = 0L

    override suspend fun rules(): ScenarioRules = rules
}

class FakeReportPreviewRepository(
    private val projection: ProjectionRepository,
    private val unusual: UnusualRepository,
) : ReportPreviewRepository {
    override fun previews(): Flow<ReportPreviews> =
        combine(projection.projection(), unusual.report(DateRange()), ::ReportPreviews)
}

class FakeCompareRepository : CompareRepository {
    private val saved = MutableStateFlow(CompareSelection())

    override fun selection(): Flow<CompareSelection> = saved

    override fun compare(tagIds: List<Long>, range: DateRange): Flow<TagComparison> = flowOf(TagComparison.EMPTY)

    override suspend fun setTagIds(tagIds: List<Long>) {
        saved.value = saved.value.copy(tagIds = tagIds)
    }

    override suspend fun setPeriod(period: InsightsPeriod) {
        saved.value = saved.value.copy(period = period)
    }
}

class FakeProjectionRepository : ProjectionRepository {
    private val data =
        MutableStateFlow(
            ProjectionData(
                method = ProjectionMethod.Weighted,
                recorded = emptyList(),
                transactionCount = 0,
                report = ProjectionReport(
                    ProjectionMethod.Weighted,
                    emptyList(),
                    emptyList(),
                    null,
                    0L,
                    0.0,
                    emptyList(),
                ),
                yearEnd = null,
            ),
        )

    override fun projection(): Flow<ProjectionData> = data

    override suspend fun setMethod(method: ProjectionMethod) {
        data.value = data.value.copy(method = method)
    }

    override suspend fun record(entry: StoredProjection) {
        data.value = data.value.copy(recorded = data.value.recorded + entry)
    }
}

class FakeIncomeRepository : IncomeRepository {
    private val steps = MutableStateFlow(IncomeSteps())

    override fun incomeSteps(): Flow<IncomeSteps> = steps

    override suspend fun setIncomeSteps(steps: List<IncomeStep>) {
        this.steps.value = IncomeSteps(steps, saved = true)
    }

    override fun lifestyleInflation(asOf: LocalDate): Flow<LifestyleInflation> = flowOf(LifestyleInflation.NeedsIncome)
}

class FakeExpenseRepository(initial: List<Expense>) : ExpenseRepository {
    val items = MutableStateFlow(initial)
    private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1

    override fun expenses(query: ExpenseQuery): Flow<Page<Expense>> = items.map { all ->
        val filtered = matching(all, query)
        Page(
            filtered.drop(query.page * query.pageSize).take(query.pageSize),
            filtered.size.toLong(),
            query.page,
            query.pageSize,
        )
    }

    override fun expense(id: Long): Flow<Expense> = items.map { all -> all.first { it.id == id } }

    override fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>> = flowOf(emptyList())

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

    override suspend fun get(id: Long): Expense = items.value.first { it.id == id }

    override suspend fun create(draft: ExpenseDraft): Expense = error("not used")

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

    override suspend fun deleteMany(ids: List<Long>): List<Expense> = ids.map { delete(it) }

    override suspend fun restoreMany(deleted: List<Expense>): List<Expense> = deleted.map { restore(it) }

    override suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int = 0

    private fun matching(all: List<Expense>, query: ExpenseQuery): List<Expense> {
        val filtered =
            all.filter { row ->
                val tagIds = row.tags.map { it.id }
                (query.includeTagIds.isEmpty() || tagIds.any { it in query.includeTagIds }) &&
                    tagIds.none { it in query.excludeTagIds } &&
                    inRange(row.spentOn, query.range) &&
                    (query.amount.minMinor?.let { row.mainAmountMinor >= it } ?: true) &&
                    (query.amount.maxMinor?.let { row.mainAmountMinor <= it } ?: true)
            }
        return when (query.sort) {
            ExpenseSort.Newest -> filtered.sortedWith(
                compareByDescending<Expense> {
                    it.spentAt
                }.thenByDescending { it.id },
            )

            ExpenseSort.Oldest -> filtered.sortedWith(compareBy<Expense> { it.spentAt }.thenBy { it.id })

            ExpenseSort.HighestAmount -> filtered.sortedByDescending { it.mainAmountMinor }

            ExpenseSort.LowestAmount -> filtered.sortedBy { it.mainAmountMinor }
        }
    }

    private fun inRange(day: LocalDate, range: DateRange): Boolean =
        (range.from == null || !day.isBefore(range.from)) && (range.to == null || !day.isAfter(range.to))
}

class FakeTagRepository : TagRepository {
    override suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion> = emptyList()

    override fun tags(): Flow<List<Tag>> = flowOf(ALL_TAGS)

    override fun mostUsed(limit: Int): Flow<List<Tag>> = flowOf(ALL_TAGS.take(limit))

    override fun payeeUsualWindow(): Int = 20

    override fun usage(): Flow<Map<Long, Long>> = flowOf(emptyMap())

    override suspend fun renameCategory(from: String, to: String): Int = 0

    override suspend fun create(draft: TagDraft): Tag = error("not used")

    override suspend fun update(id: Long, draft: TagDraft): Tag = error("not used")

    override suspend fun delete(id: Long) = Unit
}

class FakeReportRepository : ReportRepository {
    override fun firstSpentOn(): Flow<LocalDate?> = flowOf(null)

    override fun monthPace(today: LocalDate): Flow<MonthPace> = flowOf(
        MonthPace(
            YearMonth.from(today).toString(),
            PACE_DAY,
            PACE_DAYS,
            PACE_SPENT_MINOR,
            null,
            null,
            null,
            null,
            PACE_SPENT_MINOR,
        ),
    )

    override fun overview(from: LocalDate, to: LocalDate, today: LocalDate, groupBy: GroupBy): Flow<Overview> =
        flowOf(Overview(from, to, 1, 0, 0, 0, emptyList(), emptyList()))

    override fun analyze(range: DateRange): Flow<AnalyticsReport> = emptyFlow()

    override fun categorySeries(name: String, range: DateRange): Flow<CategorySeries> = emptyFlow()

    override fun analyzeSpending(range: DateRange): Flow<AnalyticsReport> = emptyFlow()

    override fun drillDown(filter: DrillFilter, from: LocalDate, to: LocalDate, today: LocalDate): Flow<DrillDown> =
        emptyFlow()

    override fun spendingTiers(exponent: Int): Flow<List<SpendingTier>> = flowOf(emptyList())

    override fun overview(ranges: List<DateRange>, today: LocalDate, groupBy: GroupBy): Flow<Overview> = emptyFlow()

    override fun analyzeSpending(ranges: List<DateRange>): Flow<AnalyticsReport> = emptyFlow()

    override fun drillDown(parts: List<DrillPart>, today: LocalDate): Flow<DrillDown> = emptyFlow()
}

class FakePreferencesRepository : PreferencesRepository {
    val prefs = MutableStateFlow(Preferences())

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

    override suspend fun setInsightsMonthlyRange(range: MonthlyTotalsRange) =
        prefs.update { it.copy(insightsMonthlyRange = range) }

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

class FakeCurrencyRepository : CurrencyRepository {
    override suspend fun currencies(): List<Currency> = listOf(PHP)

    override fun mainCurrency(): Flow<Currency> = flowOf(PHP)

    override suspend fun evaluateAmount(expression: String, currencyCode: String): Long = 0

    override suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long = 0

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

class FakeBackupRepository : BackupRepository {
    override fun stats(): Flow<DbStats> = flowOf(DbStats(0, 0, 0, 0))

    override suspend fun validate(source: FileLocation): BackupSummary = BackupSummary(0, 0, 0)

    override suspend fun restore(source: FileLocation) = Unit

    override suspend fun snapshot(target: FileLocation): Long = 0

    override suspend fun defaultCsvColumns(): List<CsvColumn> = emptyList()

    override suspend fun exportCsv(columns: List<CsvColumn>): ByteArray = ByteArray(0)

    override suspend fun exportCsv(columns: List<CsvColumn>, target: FileLocation): Int = 0

    override suspend fun importCsv(bytes: ByteArray): CsvImportResult = CsvImportResult(0, 0)

    override suspend fun importCsv(source: FileLocation): CsvImportResult = CsvImportResult(0, 0)
}

class FakeCsvExportRepository : CsvExportRepository {
    override suspend fun defaultHeaders(columns: List<CsvColumn>): List<String> = columns.map { it.header }

    override suspend fun summary(request: CsvExportRequest): CsvExportSummary = CsvExportSummary("", 0, 0, emptyList())

    override suspend fun export(request: CsvExportRequest, target: FileLocation): Int = 0

    override suspend fun share(request: CsvExportRequest, fileName: String): String = ""

    override fun presets(): Flow<List<CsvPreset>> = flowOf(emptyList())

    override suspend fun savePreset(preset: CsvPreset) = Unit

    override suspend fun deletePreset(name: String) = Unit
}

class FakeDebugLog : DebugLogRepository {
    override fun info(): Flow<DebugLogInfo> = flowOf(DebugLogInfo(false, 0, 0))

    override fun lines(): Flow<List<String>> = flowOf(emptyList())

    override suspend fun setEnabled(enabled: Boolean) = Unit

    override suspend fun clear() = Unit

    override suspend fun export(target: FileLocation) = Unit

    override fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>) = Unit
}

class TestApplication : AkonApplication() {
    override val container: FakeContainer by lazy { FakeContainer() }
}
