package com.wineff.akonmoney.data.report

import com.wineff.akonmoney.data.core.CoreRunner
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.report.AnalyticsReport
import com.wineff.akonmoney.domain.report.CategorySeries
import com.wineff.akonmoney.domain.report.GroupBy
import com.wineff.akonmoney.domain.report.MonthPace
import com.wineff.akonmoney.domain.report.Overview
import com.wineff.akonmoney.domain.repository.ReportRepository
import com.wineff.akonmoney.ffi.GroupByInput
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

internal class ReportRepositoryImpl(private val runner: CoreRunner) : ReportRepository {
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

    override fun analyze(range: DateRange): Flow<AnalyticsReport> =
        runner.observe { store.analyze(range.fromText(), range.toText(), zoneMinutes()).toDomain() }

    override fun categorySeries(name: String, range: DateRange): Flow<CategorySeries> =
        runner.observe { store.categorySeries(name, range.fromText(), range.toText(), zoneMinutes()).toDomain() }
}

private fun DateRange.fromText(): String = from?.toString().orEmpty()

private fun DateRange.toText(): String = to?.toString().orEmpty()

private fun GroupBy.toInput(): GroupByInput = when (this) {
    GroupBy.Category -> GroupByInput.CATEGORY
    GroupBy.Tag -> GroupByInput.TAG
}
