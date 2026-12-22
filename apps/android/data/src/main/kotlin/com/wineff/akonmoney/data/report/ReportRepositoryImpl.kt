package com.wineff.akonmoney.data.report

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.data.core.toDomain
import com.wineff.akonmoney.data.expense.toInput
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.CategorySeries
import com.wineff.akonmoney.domain.report.DrillDown
import com.wineff.akonmoney.domain.report.DrillFilter
import com.wineff.akonmoney.domain.report.DrillPart
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.report.SpendingTier
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.ffi.DateRangeInput
import com.wineff.akonmoney.ffi.DrillPartInput
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.time.LocalDate

internal class ReportRepositoryImpl(private val runner: CoreRunner) : ReportRepository {
    override fun firstSpentOn(): Flow<LocalDate?> = runner.observe {
        store.listExpenses(FIRST_EXPENSE_QUERY.toInput()).toDomain(currencies, zone).items.firstOrNull()?.spentOn
    }

    override fun monthPace(today: LocalDate): Flow<MonthPace> =
        runner.observe { store.monthPace(today.toString(), zoneMinutes()).toDomain() }

    override fun overview(from: LocalDate, to: LocalDate, today: LocalDate, groupBy: GroupBy): Flow<Overview> =
        runner.observe {
            store.overview(
                from.toString(),
                to.toString(),
                today.toString(),
                groupBy.toInput(),
                zoneMinutes(),
            ).toDomain()
        }

    override fun overview(ranges: List<DateRange>, today: LocalDate, groupBy: GroupBy): Flow<Overview> =
        runner.observe {
            store.overviewRanges(ranges.map { it.toInput() }, today.toString(), groupBy.toInput(), zoneMinutes())
                .toDomain()
        }

    override fun analyze(range: DateRange): Flow<AnalyticsReport> =
        runner.observe { store.analyze(range.fromText(), range.toText(), zoneMinutes()).toDomain() }

    override fun categorySeries(name: String, range: DateRange): Flow<CategorySeries> =
        runner.observe { store.categorySeries(name, range.fromText(), range.toText(), zoneMinutes()).toDomain() }

    override fun analyzeSpending(range: DateRange): Flow<AnalyticsReport> =
        runner.observe { store.analyzeSpending(range.fromText(), range.toText(), zoneMinutes()).toDomain() }

    override fun analyzeSpending(ranges: List<DateRange>): Flow<AnalyticsReport> =
        runner.observe { store.analyzeSpendingRanges(ranges.map { it.toInput() }, zoneMinutes()).toDomain() }

    override fun drillDown(parts: List<DrillPart>, today: LocalDate): Flow<DrillDown> = runner.observe {
        val inputs = parts.map { DrillPartInput(it.filter.toInput(), it.from.toString(), it.to.toString()) }
        val drill = store.drillDownParts(inputs, today.toString(), zoneMinutes())
        drill.toDomain(drill.expenses.map { it.toDomain(currencies, zone) })
    }

    override fun drillDown(filter: DrillFilter, from: LocalDate, to: LocalDate, today: LocalDate): Flow<DrillDown> =
        runner.observe {
            val drill = store.drillDown(
                filter.toInput(),
                from.toString(),
                to.toString(),
                today.toString(),
                zoneMinutes(),
            )
            drill.toDomain(drill.expenses.map { it.toDomain(currencies, zone) })
        }

    override fun spendingTiers(exponent: Int): Flow<List<SpendingTier>> = flow {
        emit(runner.call { core.spendingTiers(exponent).map { SpendingTier(it.label, it.minMinor, it.maxMinor) } })
    }
}

private val FIRST_EXPENSE_QUERY = ExpenseQuery(sort = ExpenseSort.Oldest, pageSize = 1)

private fun DateRange.fromText(): String = from?.toString().orEmpty()

private fun DateRange.toText(): String = to?.toString().orEmpty()

private fun DateRange.toInput(): DateRangeInput = DateRangeInput(fromText(), toText())
