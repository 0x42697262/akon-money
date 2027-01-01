package com.wineff.akonmoney.domain.repository

import com.wineff.akonmoney.domain.model.AppStateEntry
import com.wineff.akonmoney.domain.model.BackupSummary
import com.wineff.akonmoney.domain.model.CsvColumn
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
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.model.MainCurrencyChange
import com.wineff.akonmoney.domain.model.Page
import com.wineff.akonmoney.domain.model.RateNeed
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
import com.wineff.akonmoney.domain.report.IncomeStep
import com.wineff.akonmoney.domain.report.IncomeSteps
import com.wineff.akonmoney.domain.report.LifestyleInflation
import com.wineff.akonmoney.domain.report.MomentumOptions
import com.wineff.akonmoney.domain.report.MomentumReport
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.ProjectionData
import com.wineff.akonmoney.domain.report.ProjectionMethod
import com.wineff.akonmoney.domain.report.ReportPreviews
import com.wineff.akonmoney.domain.report.SavedScenario
import com.wineff.akonmoney.domain.report.ScenarioBaseline
import com.wineff.akonmoney.domain.report.ScenarioEdit
import com.wineff.akonmoney.domain.report.ScenarioImpact
import com.wineff.akonmoney.domain.report.ScenarioProposal
import com.wineff.akonmoney.domain.report.ScenarioRule
import com.wineff.akonmoney.domain.report.ScenarioRules
import com.wineff.akonmoney.domain.report.ScenariosReport
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.report.StoredProjection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.UnusualSpending
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

interface ExpenseRepository {
    fun expenses(query: ExpenseQuery): Flow<Page<Expense>>

    fun expense(id: Long): Flow<Expense>

    fun daySummaries(query: ExpenseQuery): Flow<List<DaySummary>>

    fun monthCurves(query: ExpenseQuery, asOf: LocalDate): Flow<List<MonthCurve>>

    suspend fun get(id: Long): Expense

    suspend fun create(draft: ExpenseDraft): Expense

    suspend fun update(id: Long, draft: ExpenseDraft): Expense

    suspend fun delete(id: Long): Expense

    suspend fun restore(deleted: Expense): Expense

    suspend fun deleteMany(ids: List<Long>): List<Expense>

    suspend fun restoreMany(deleted: List<Expense>): List<Expense>

    suspend fun retag(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Int
}

interface UsuallyNextRepository {
    fun predictions(today: LocalDate): Flow<List<UsualNext>>

    suspend fun dismiss(prediction: UsualNext, today: LocalDate)
}

interface DateRepairRepository {
    fun expensesNeedingDate(): Flow<List<UndatedExpense>>

    suspend fun setDate(id: Long, date: LocalDate)
}

interface TagRepository {
    fun tags(): Flow<List<Tag>>

    fun mostUsed(limit: Int): Flow<List<Tag>>

    fun usage(): Flow<Map<Long, Long>>

    suspend fun suggest(query: TagQuery, limit: Int): List<TagSuggestion>

    fun payeeUsualWindow(): Int

    suspend fun renameCategory(from: String, to: String): Int

    suspend fun create(draft: TagDraft): Tag

    suspend fun update(id: Long, draft: TagDraft): Tag

    suspend fun delete(id: Long)
}

interface ReportRepository {
    fun firstSpentOn(): Flow<LocalDate?>

    fun monthPace(today: LocalDate): Flow<MonthPace>

    fun overview(from: LocalDate, to: LocalDate, today: LocalDate, groupBy: GroupBy): Flow<Overview>

    fun overview(ranges: List<DateRange>, today: LocalDate, groupBy: GroupBy): Flow<Overview>

    fun analyze(range: DateRange): Flow<AnalyticsReport>

    fun categorySeries(name: String, range: DateRange): Flow<CategorySeries>

    fun analyzeSpending(range: DateRange): Flow<AnalyticsReport>

    fun analyzeSpending(ranges: List<DateRange>): Flow<AnalyticsReport>

    fun drillDown(filter: DrillFilter, from: LocalDate, to: LocalDate, today: LocalDate): Flow<DrillDown>

    fun drillDown(parts: List<DrillPart>, today: LocalDate): Flow<DrillDown>

    fun spendingTiers(exponent: Int): Flow<List<SpendingTier>>
}

interface IncomeRepository {
    fun incomeSteps(): Flow<IncomeSteps>

    suspend fun setIncomeSteps(steps: List<IncomeStep>)

    fun lifestyleInflation(asOf: LocalDate): Flow<LifestyleInflation>
}

interface ProjectionRepository {
    fun projection(): Flow<ProjectionData>

    suspend fun setMethod(method: ProjectionMethod)

    suspend fun record(entry: StoredProjection)
}

interface CompareRepository {
    fun selection(): Flow<CompareSelection>

    fun compare(tagIds: List<Long>, range: DateRange): Flow<TagComparison>

    suspend fun setTagIds(tagIds: List<Long>)

    suspend fun setPeriod(period: InsightsPeriod)
}

interface UnusualRepository {
    fun report(range: DateRange): Flow<UnusualSpending>
}

interface MomentumRepository {
    fun report(range: DateRange, options: MomentumOptions): Flow<MomentumReport>
}

interface ImpulseRepository {
    fun report(range: DateRange, options: ImpulseOptions): Flow<ImpulseReport>
}

interface ScenariosRepository {
    fun report(): Flow<ScenariosReport>

    fun saved(): Flow<List<SavedScenario>>

    suspend fun replaceSaved(scenarios: List<SavedScenario>)

    suspend fun apply(
        baseline: ScenarioBaseline,
        rules: List<ScenarioRule>,
        growthBasisPoints: Int,
        years: Int,
    ): ScenarioImpact

    suspend fun solve(baseline: ScenarioBaseline, targetMinor: Long, leaveBills: Boolean): ScenarioProposal

    suspend fun goal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): GoalTimeline?

    suspend fun rule(tag: String, edit: ScenarioEdit, exponent: Int): ScenarioRule

    suspend fun limit(text: String, currencyCode: String): Long

    suspend fun rules(): ScenarioRules
}

interface ReportPreviewRepository {
    fun previews(): Flow<ReportPreviews>
}

interface BackupRepository {
    fun stats(): Flow<DbStats>

    suspend fun validate(source: FileLocation): BackupSummary

    suspend fun restore(source: FileLocation)

    suspend fun snapshot(target: FileLocation): Long

    suspend fun defaultCsvColumns(): List<CsvColumn>

    suspend fun exportCsv(columns: List<CsvColumn>): ByteArray

    suspend fun exportCsv(columns: List<CsvColumn>, target: FileLocation): Int

    suspend fun importCsv(bytes: ByteArray): CsvImportResult

    suspend fun importCsv(source: FileLocation): CsvImportResult
}

interface CsvExportRepository {
    suspend fun defaultHeaders(columns: List<CsvColumn>): List<String>

    suspend fun summary(request: CsvExportRequest): CsvExportSummary

    suspend fun export(request: CsvExportRequest, target: FileLocation): Int

    suspend fun share(request: CsvExportRequest, fileName: String): String

    fun presets(): Flow<List<CsvPreset>>

    suspend fun savePreset(preset: CsvPreset)

    suspend fun deletePreset(name: String)
}

interface CurrencyRepository {
    suspend fun currencies(): List<Currency>

    fun mainCurrency(): Flow<Currency>

    suspend fun evaluateAmount(expression: String, currencyCode: String): Long

    suspend fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long

    suspend fun rateFor(currencyCode: String, date: LocalDate): RateResolution

    suspend fun setManualRate(currencyCode: String, date: LocalDate, rate: String): ExchangeRate

    suspend fun refreshProvisional(): Int

    fun savedRates(): Flow<List<SavedRate>>

    fun changeMainCurrency(
        currencyCode: String,
        manualRates: Map<RateNeed, String> = emptyMap(),
    ): Flow<MainCurrencyChange>
}

interface PreferencesRepository {
    fun preferences(): Flow<Preferences>

    fun entries(): Flow<List<AppStateEntry>>

    suspend fun setThemeMode(mode: ThemeMode)

    suspend fun setThemePreset(preset: ThemePreset)

    suspend fun setPureBlack(enabled: Boolean)

    suspend fun setDynamicColor(enabled: Boolean)

    suspend fun setHomeStartPage(page: HomePage)

    suspend fun setHistoryStartPage(page: HistoryPage)

    suspend fun setInsightsGroupBy(groupBy: GroupBy)

    suspend fun setInsightsPeriod(period: InsightsPeriod)

    suspend fun setShowTransactionIds(enabled: Boolean)

    suspend fun setModifiableTagIds(enabled: Boolean)

    suspend fun setCategories(categories: List<String>)

    suspend fun setTagOrder(tagIds: List<Long>)

    suspend fun setIncome(income: Income)

    suspend fun setOnlineRates(enabled: Boolean)

    suspend fun setAddSheetCurrencies(codes: List<String>)

    suspend fun setHomeStartLastViewed()

    suspend fun setHomeLastPage(page: HomePage)

    suspend fun setHistoryStartLastViewed()

    suspend fun setHistoryLastPage(page: HistoryPage)

    suspend fun setUnusualDayFactor(factor: Double)

    suspend fun setUnusualDayMax(maxPerMonth: Int)

    suspend fun setWeekStart(weekStart: WeekStart)

    suspend fun setMostUsedTagCount(count: Int)

    suspend fun setSwipeDelete(swipe: SwipeDelete)

    suspend fun setInsightsMonthlyRange(range: MonthlyTotalsRange)

    suspend fun setTagIcon(tagId: Long, icon: String?)

    suspend fun resetTagIcons()

    suspend fun resetInsightsFilter()

    suspend fun setRowStyle(style: RowStyle)

    suspend fun setTagIconsMode(mode: TagIconsMode)

    suspend fun setEmptyNoteMode(mode: EmptyNoteMode)

    suspend fun setEmptyNoteText(text: String)

    suspend fun setHistoryGroup(group: HistoryGroup)

    suspend fun setHeaderTapFilter(enabled: Boolean)

    suspend fun setRepeatLabel(value: RepeatLabel)

    suspend fun setChartSelectMode(value: ChartSelectMode)

    suspend fun setAddButtonStyle(value: AddButtonStyle)

    suspend fun setPayeeTagMode(value: PayeeTagMode)

    suspend fun setBreakdownGroupBy(groupBy: GroupBy)

    suspend fun setRecentColors(colors: List<String>)

    suspend fun setMomentumSettings(settings: MomentumSettings)

    suspend fun setImpulseSettings(settings: ImpulseSettings)

    suspend fun setScenariosSettings(settings: ScenariosSettings)
}
