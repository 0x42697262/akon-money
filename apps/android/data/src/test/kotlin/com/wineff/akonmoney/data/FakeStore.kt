package com.wineff.akonmoney.data

import com.wineff.akonmoney.data.core.AkonCore
import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.EventLog
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.repository.LogLevel
import com.wineff.akonmoney.ffi.AnalyticsReportOut
import com.wineff.akonmoney.ffi.AppStateEntryOut
import com.wineff.akonmoney.ffi.BackupSummaryOut
import com.wineff.akonmoney.ffi.BatchDuplicateOut
import com.wineff.akonmoney.ffi.CategorySeriesOut
import com.wineff.akonmoney.ffi.CsvColumnConfigOut
import com.wineff.akonmoney.ffi.CsvExportFilterInput
import com.wineff.akonmoney.ffi.CsvExportSummaryOut
import com.wineff.akonmoney.ffi.CsvImportOut
import com.wineff.akonmoney.ffi.CsvSeparatorInput
import com.wineff.akonmoney.ffi.CurrencyOut
import com.wineff.akonmoney.ffi.CurrencyRateInput
import com.wineff.akonmoney.ffi.DateRangeInput
import com.wineff.akonmoney.ffi.DaySummaryOut
import com.wineff.akonmoney.ffi.DbStatsOut
import com.wineff.akonmoney.ffi.DrillDownOut
import com.wineff.akonmoney.ffi.DrillFilterInput
import com.wineff.akonmoney.ffi.DrillPartInput
import com.wineff.akonmoney.ffi.DuplicateQueryInput
import com.wineff.akonmoney.ffi.ErrorCode
import com.wineff.akonmoney.ffi.ExpensePageOut
import com.wineff.akonmoney.ffi.ExpenseQueryInput
import com.wineff.akonmoney.ffi.ExpenseRecordOut
import com.wineff.akonmoney.ffi.ExtendedOptionsInput
import com.wineff.akonmoney.ffi.ExtendedReportOut
import com.wineff.akonmoney.ffi.FfiException
import com.wineff.akonmoney.ffi.GroupByInput
import com.wineff.akonmoney.ffi.ImpulseOptionsInput
import com.wineff.akonmoney.ffi.ImpulseOut
import com.wineff.akonmoney.ffi.IncomeStepInput
import com.wineff.akonmoney.ffi.LifestyleInflationOut
import com.wineff.akonmoney.ffi.MomentumOptionsInput
import com.wineff.akonmoney.ffi.MomentumOut
import com.wineff.akonmoney.ffi.MonthCurveOut
import com.wineff.akonmoney.ffi.MonthPaceOut
import com.wineff.akonmoney.ffi.NewExpenseInput
import com.wineff.akonmoney.ffi.NewTagInput
import com.wineff.akonmoney.ffi.OcrPageInput
import com.wineff.akonmoney.ffi.OverviewOut
import com.wineff.akonmoney.ffi.PayeeTagModeInput
import com.wineff.akonmoney.ffi.RateInputRecord
import com.wineff.akonmoney.ffi.RateNeedOut
import com.wineff.akonmoney.ffi.ReceiptDuplicateOut
import com.wineff.akonmoney.ffi.ReceiptParseOut
import com.wineff.akonmoney.ffi.RestoreOutcomeOut
import com.wineff.akonmoney.ffi.SavedWhatIfRecord
import com.wineff.akonmoney.ffi.SpendingTierOut
import com.wineff.akonmoney.ffi.StoreInterface
import com.wineff.akonmoney.ffi.StoredRateOut
import com.wineff.akonmoney.ffi.SuggestQueryInput
import com.wineff.akonmoney.ffi.SuggestSourceInput
import com.wineff.akonmoney.ffi.SuggestedTagOut
import com.wineff.akonmoney.ffi.TagComparisonOut
import com.wineff.akonmoney.ffi.TagOut
import com.wineff.akonmoney.ffi.TagUsageOut
import com.wineff.akonmoney.ffi.UndatedExpenseOut
import com.wineff.akonmoney.ffi.UsualNextOut
import com.wineff.akonmoney.ffi.WhatIfBaselineRecord
import com.wineff.akonmoney.ffi.WhatIfEditInput
import com.wineff.akonmoney.ffi.WhatIfGoalOut
import com.wineff.akonmoney.ffi.WhatIfImpactOut
import com.wineff.akonmoney.ffi.WhatIfProposalOut
import com.wineff.akonmoney.ffi.WhatIfReportOut
import com.wineff.akonmoney.ffi.WhatIfRuleRecord
import com.wineff.akonmoney.ffi.WhatIfRulesOut
import kotlinx.coroutines.CoroutineDispatcher
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

val MANILA: ZoneId = ZoneId.of("Asia/Manila")

fun clockAt(instant: String): Clock = Clock.fixed(Instant.parse(instant), MANILA)

val TEST_CURRENCIES =
    listOf(
        CurrencyOut("PHP", "₱", 2, true),
        CurrencyOut("USD", "$", 2, true),
        CurrencyOut("JPY", "¥", 0, true),
        CurrencyOut("VND", "₫", 0, false),
    )

val TEST_TIERS =
    mapOf(
        2 to listOf(SpendingTierOut("Micro", null, 2_000), SpendingTierOut("Massive", 2_001, null)),
        0 to listOf(SpendingTierOut("Micro", null, 20), SpendingTierOut("Massive", 21, null)),
    )

open class FakeStore : StoreInterface {
    val appState = linkedMapOf<String, String>()
    val payeeModes = mutableListOf<PayeeTagModeInput>()
    val suggestSources = mutableListOf<SuggestSourceInput>()
    var usualNext: List<UsualNextOut> = emptyList()
    val usualNextAsked = mutableListOf<Triple<String, String, PayeeTagModeInput>>()
    val usualNextDismissed = mutableListOf<List<String>>()
    var usualNextFailures = 0
    val rates = mutableMapOf<Triple<String, String, String>, StoredRateOut>()
    var mainCode = "PHP"

    private fun unsupported(): Nothing = throw UnsupportedOperationException()

    override fun analyze(from: String, to: String, zoneId: String): AnalyticsReportOut = unsupported()

    override fun analyzeSpending(from: String, to: String, zoneId: String): AnalyticsReportOut = unsupported()

    override fun analyzeSpendingRanges(ranges: List<DateRangeInput>, zoneId: String): AnalyticsReportOut = unsupported()

    override fun overviewRanges(
        ranges: List<DateRangeInput>,
        today: String,
        groupBy: GroupByInput,
        zoneId: String,
    ): OverviewOut = unsupported()

    override fun drillDownParts(parts: List<DrillPartInput>, today: String, zoneId: String): DrillDownOut =
        unsupported()

    override fun drillDown(
        filter: DrillFilterInput,
        fromDate: String,
        toDate: String,
        today: String,
        zoneId: String,
    ): DrillDownOut = unsupported()

    override fun extendedMetrics(
        from: String,
        to: String,
        options: ExtendedOptionsInput,
        zoneId: String,
    ): ExtendedReportOut = unsupported()

    override fun momentum(from: String, to: String, options: MomentumOptionsInput, zoneId: String): MomentumOut =
        unsupported()

    override fun impulse(from: String, to: String, options: ImpulseOptionsInput, zoneId: String): ImpulseOut =
        unsupported()

    override fun whatIfs(zoneId: String): WhatIfReportOut = unsupported()

    override fun savedWhatIfs(): List<SavedWhatIfRecord> = unsupported()

    override fun replaceSavedWhatIfs(scenarios: List<SavedWhatIfRecord>): Unit = unsupported()

    override fun applyRate(fromCode: String, rate: RateInputRecord): Long = unsupported()

    override fun categorySeries(name: String, from: String, to: String, zoneId: String): CategorySeriesOut =
        unsupported()

    override fun compareTags(tagIds: List<Long>, from: String, to: String, zoneId: String): TagComparisonOut =
        unsupported()

    override fun createExpense(input: NewExpenseInput, zoneId: String): ExpenseRecordOut = unsupported()

    override fun createTag(input: NewTagInput): TagOut = unsupported()

    override fun dbStats(): DbStatsOut = unsupported()

    override fun defaultCsvColumns(): List<CsvColumnConfigOut> = unsupported()

    override fun deleteExpense(id: Long): Unit = unsupported()

    override fun deleteExpenses(ids: List<Long>, zoneId: String): List<ExpenseRecordOut> = unsupported()

    override fun restoreExpenses(inputs: List<NewExpenseInput>, zoneId: String): List<ExpenseRecordOut> = unsupported()

    override fun saveExpenseDrafts(drafts: List<NewExpenseInput>, zoneId: String): List<ExpenseRecordOut> =
        unsupported()

    override fun suggestTags(
        queries: List<SuggestQueryInput>,
        storeName: String?,
        zoneId: String,
        limit: UInt,
        payeeMode: PayeeTagModeInput,
    ): List<List<SuggestedTagOut>> {
        payeeModes += payeeMode
        suggestSources += queries.map { it.source }
        return queries.map { emptyList() }
    }

    override fun usuallyNext(today: String, zoneId: String, payeeMode: PayeeTagModeInput): List<UsualNextOut> {
        usualNextAsked += Triple(today, zoneId, payeeMode)
        if (usualNextFailures > 0) {
            usualNextFailures -= 1
            throw FfiException.Storage(ErrorCode.StorageFailed, "usually next unreadable")
        }
        return usualNext
    }

    override fun dismissUsuallyNext(member: String, today: String, zoneId: String) {
        usualNextDismissed += listOf(member, today, zoneId)
    }

    override fun findDuplicates(rows: List<DuplicateQueryInput>, zoneId: String): List<ReceiptDuplicateOut> =
        unsupported()

    override fun findDuplicatesInBatch(
        rows: List<DuplicateQueryInput>,
        photos: List<UInt>,
        candidates: List<Boolean>,
        zoneId: String,
    ): List<BatchDuplicateOut> = unsupported()

    override fun deleteTag(id: Long): Unit = unsupported()

    override fun tagUsage(): List<TagUsageOut> = unsupported()

    override fun renameCategory(from: String, to: String): Long = unsupported()

    override fun exportCsv(columns: List<CsvColumnConfigOut>, zoneId: String): ByteArray = unsupported()

    override fun defaultCsvHeaders(columns: List<CsvColumnConfigOut>): List<String> = unsupported()

    override fun exportCsvFiltered(
        columns: List<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zoneId: String,
    ): ByteArray = unsupported()

    override fun csvExportSummary(
        columns: List<CsvColumnConfigOut>,
        filter: CsvExportFilterInput,
        separator: CsvSeparatorInput,
        zoneId: String,
    ): CsvExportSummaryOut = unsupported()

    override fun getExpense(id: Long, zoneId: String): ExpenseRecordOut = unsupported()

    override fun expensesNeedingDate(zoneId: String): List<UndatedExpenseOut> = unsupported()

    override fun setSpentAt(id: Long, spentAt: String, zoneId: String): ExpenseRecordOut = unsupported()

    override fun importCsv(bytes: ByteArray): Long = unsupported()

    override fun importCsvSummary(bytes: ByteArray): CsvImportOut = unsupported()

    override fun latestRate(fromCode: String, toCode: String): StoredRateOut? = rates.values
        .filter { it.fromCode == fromCode && it.toCode == toCode }
        .maxByOrNull { it.rateDate }

    override fun listAppState(): List<AppStateEntryOut> =
        appState.map { (key, value) -> AppStateEntryOut(key, 1, value, "2026-11-15T00:00:00Z") }

    override fun listExpenses(query: ExpenseQueryInput, zoneId: String): ExpensePageOut = unsupported()

    override fun daySummaries(query: ExpenseQueryInput, zoneId: String): List<DaySummaryOut> = unsupported()

    override fun listTags(): List<TagOut> = unsupported()

    override fun mainCurrency(): CurrencyOut = TEST_CURRENCIES.first { it.code == mainCode }

    override fun mostUsedDollar(): String = "USD"

    override fun readReceipt(page: OcrPageInput, zoneId: String): ReceiptParseOut = unsupported()

    override fun recentCurrencies(limit: UInt): List<String> = emptyList()

    override fun monthPace(today: String, zoneId: String): MonthPaceOut = unsupported()

    override fun monthCurves(query: ExpenseQueryInput, asOf: String, zoneId: String): List<MonthCurveOut> =
        unsupported()

    override fun lifestyleInflationSteps(
        steps: List<IncomeStepInput>,
        asOf: String,
        zoneId: String,
    ): LifestyleInflationOut = unsupported()

    override fun mostUsedTags(limit: Long): List<TagOut> = unsupported()

    override fun overview(
        fromDate: String,
        toDate: String,
        today: String,
        groupBy: GroupByInput,
        zoneId: String,
    ): OverviewOut = unsupported()

    override fun provisionalRateNeeds(): List<RateNeedOut> = unsupported()

    override fun putAppState(key: String, value: String): AppStateEntryOut {
        appState[key] = value
        return AppStateEntryOut(key, 1, value, "2026-11-15T00:00:00Z")
    }

    override fun rebaseMainCurrency(newMainCode: String, rates: List<CurrencyRateInput>, zoneId: String): Long =
        unsupported()

    override fun rebaseRateNeeds(newMainCode: String, zoneId: String): List<RateNeedOut> = unsupported()

    override fun rememberRate(fromCode: String, toCode: String, rate: RateInputRecord) {
        val source =
            when (rate.source.name) {
                "ECB_PROVISIONAL" -> "ecb_provisional"
                else -> rate.source.name.lowercase()
            }
        rates[Triple(fromCode, toCode, rate.date)] = StoredRateOut(fromCode, toCode, rate.date, rate.rate, source)
    }

    override fun restoreDb(candidatePath: String): RestoreOutcomeOut = unsupported()

    override fun retagExpenses(expenseIds: List<Long>, addTagIds: List<Long>, removeTagIds: List<Long>): Long =
        unsupported()

    override fun schemaVersion(): Long = unsupported()

    override fun pendingRebaseCount(): ULong = 0uL

    override fun snapshotDb(destPath: String): Long = unsupported()

    override fun updateExpense(id: Long, input: NewExpenseInput, zoneId: String): ExpenseRecordOut = unsupported()

    override fun updateTag(id: Long, input: NewTagInput): TagOut = unsupported()

    override fun validateDbFile(candidatePath: String): Unit = unsupported()

    override fun storedRate(fromCode: String, toCode: String, rateDate: String): StoredRateOut? =
        rates[Triple(fromCode, toCode, rateDate)]

    override fun listRates(): List<StoredRateOut> = rates.values
        .groupBy { it.fromCode to it.toCode }
        .map { (_, list) -> list.maxBy { it.rateDate } }
        .sortedWith(compareBy({ it.fromCode }, { it.toCode }))
}

internal class FakeCore(
    override val store: StoreInterface,
    private val whatIf: WhatIfCalls = WhatIfCalls(),
    private val knownZone: (String) -> Boolean = { true },
) : AkonCore {
    override fun currencies(): List<CurrencyOut> = TEST_CURRENCIES

    override fun evaluateAmount(expression: String, currencyCode: String): Long = throw UnsupportedOperationException()

    override fun evaluateLimit(expression: String, currencyCode: String): Long = whatIf.limit(expression, currencyCode)

    override fun whatIfRules(exponent: Int): WhatIfRulesOut = whatIf.rules(exponent)

    override fun convertAmount(amountMinor: Long, fromCode: String, rate: String, toCode: String): Long =
        throw UnsupportedOperationException()

    override fun validateBackup(path: String): BackupSummaryOut = throw UnsupportedOperationException()

    override fun spendingTiers(exponent: Int): List<SpendingTierOut> = TEST_TIERS.getValue(exponent)

    override fun isKnownZone(zoneId: String): Boolean = knownZone(zoneId)

    override fun legacyMajorToMinor(major: Double, exponent: Int): Long =
        BigDecimal(major.toString()).movePointRight(exponent).setScale(0, RoundingMode.HALF_UP).toLong()

    override fun minorToLegacyMajor(minor: Long, exponent: Int): Double = BigDecimal.valueOf(minor, exponent).toDouble()

    override fun whatIfApply(
        baseline: WhatIfBaselineRecord,
        rules: List<WhatIfRuleRecord>,
        growthBp: Int,
        years: Int,
    ): WhatIfImpactOut = whatIf.apply(baseline, rules, growthBp, years)

    override fun whatIfSolve(
        baseline: WhatIfBaselineRecord,
        targetMinor: Long,
        leaveBills: Boolean,
    ): WhatIfProposalOut = whatIf.solve(baseline, targetMinor, leaveBills)

    override fun whatIfGoal(goalMinor: Long, setAsideMinor: Long, savingsAnnualMinor: Long): WhatIfGoalOut? =
        whatIf.goal(goalMinor, setAsideMinor, savingsAnnualMinor)

    override fun whatIfRule(tag: String, edit: WhatIfEditInput, exponent: Int): WhatIfRuleRecord =
        whatIf.rule(tag, edit, exponent)

    override fun close() = Unit
}

internal class WhatIfCalls(
    val apply: (WhatIfBaselineRecord, List<WhatIfRuleRecord>, Int, Int) -> WhatIfImpactOut = { _, _, _, _ ->
        throw UnsupportedOperationException()
    },
    val solve: (WhatIfBaselineRecord, Long, Boolean) -> WhatIfProposalOut = { _, _, _ ->
        throw UnsupportedOperationException()
    },
    val goal: (Long, Long, Long) -> WhatIfGoalOut? = { _, _, _ -> throw UnsupportedOperationException() },
    val rule: (String, WhatIfEditInput, Int) -> WhatIfRuleRecord = { _, _, _ -> throw UnsupportedOperationException() },
    val limit: (String, String) -> Long = { _, _ -> throw UnsupportedOperationException() },
    val rules: (Int) -> WhatIfRulesOut = { throw UnsupportedOperationException() },
)

internal data class LoggedEvent(
    val level: LogLevel,
    val service: String,
    val event: String,
    val fields: Map<String, Any?>,
)

internal class RecordingLog : EventLog {
    val events = mutableListOf<LoggedEvent>()

    override fun record(level: LogLevel, service: String, event: String, fields: Map<String, Any?>) {
        synchronized(events) { events += LoggedEvent(level, service, event, fields) }
    }

    fun named(event: String): List<LoggedEvent> = synchronized(events) { events.filter { it.event == event } }
}

internal fun fakeRunner(
    store: StoreInterface,
    dispatcher: CoroutineDispatcher,
    clock: Clock = clockAt("2026-11-15T04:00:00Z"),
    onError: (DomainError) -> Unit = {},
    log: EventLog = RecordingLog(),
    whatIf: WhatIfCalls = WhatIfCalls(),
): CoreRunner = CoreRunner({ FakeCore(store, whatIf = whatIf) }, dispatcher, clock, onError, log)
