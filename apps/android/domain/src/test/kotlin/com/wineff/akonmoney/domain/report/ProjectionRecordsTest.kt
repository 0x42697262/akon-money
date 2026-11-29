package com.wineff.akonmoney.domain.report

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

private val OCT = YearMonth.parse("2026-10")
private val NOV = YearMonth.parse("2026-11")
private val DEC = YearMonth.parse("2026-12")

private fun stored(month: YearMonth, method: ProjectionMethod, central: Double, savedAt: String = "2026-09-30") =
    StoredProjection(month.toString(), method, central, central - 1, central + 1, savedAt)

class ProjectionRecordsTest {
    @Test
    fun `recording replaces the same month and method and appends at the end`() {
        val weightedOct = stored(OCT, ProjectionMethod.Weighted, 100.0)
        val linearOct = stored(OCT, ProjectionMethod.Linear, 200.0)
        val weightedNov = stored(NOV, ProjectionMethod.Weighted, 300.0)
        val again = stored(OCT, ProjectionMethod.Weighted, 150.0, savedAt = "2026-10-01")

        val result = ProjectionRecords.record(listOf(weightedOct, linearOct, weightedNov), again)

        assertEquals(listOf(linearOct, weightedNov, again), result)
        assertEquals(listOf(weightedOct, linearOct), ProjectionRecords.record(listOf(weightedOct), linearOct))
    }

    @Test
    fun `accuracy pairs saved projections with completed actual months only`() {
        val saved =
            listOf(
                stored(OCT, ProjectionMethod.Weighted, 100.0),
                stored(NOV, ProjectionMethod.Linear, 300.0),
                stored(DEC, ProjectionMethod.Weighted, 400.0),
                StoredProjection("bad", ProjectionMethod.Weighted, 1.0, 1.0, 1.0, "x"),
            )
        val actual = listOf(MonthTotal(OCT, 120.0), MonthTotal(NOV, 280.0))

        assertEquals(
            listOf(AccuracyRow(OCT, ProjectionMethod.Weighted, 100.0, 120.0)),
            ProjectionRecords.accuracy(saved, actual, before = NOV),
        )
        assertEquals(
            listOf(
                AccuracyRow(OCT, ProjectionMethod.Weighted, 100.0, 120.0),
                AccuracyRow(NOV, ProjectionMethod.Linear, 300.0, 280.0),
            ),
            ProjectionRecords.accuracy(saved, actual, before = DEC),
        )
    }

    @Test
    fun `accuracy keeps the last twelve rows`() {
        val months = (0L until 14L).map { OCT.minusMonths(it) }.reversed()
        val saved = months.map { stored(it, ProjectionMethod.Weighted, 10.0) }
        val actual = months.map { MonthTotal(it, 12.0) }

        val rows = ProjectionRecords.accuracy(saved, actual, before = NOV)

        assertEquals(ProjectionRecords.ACCURACY_LIMIT, rows.size)
        assertEquals(months.takeLast(ProjectionRecords.ACCURACY_LIMIT), rows.map { it.month })
    }
}
