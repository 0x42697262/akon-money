package com.wineff.akonmoney.domain.report

import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

private val OCT = YearMonth.parse("2026-10")
private val NOV = YearMonth.parse("2026-11")
private val DEC = YearMonth.parse("2026-12")

private fun stored(month: YearMonth, method: ProjectionMethod, centralMinor: Long, savedAt: String = "2026-09-30") =
    StoredProjection(month.toString(), method, centralMinor, centralMinor - 1, centralMinor + 1, savedAt)

class ProjectionRecordsTest {
    @Test
    fun `accuracy pairs saved projections with completed actual months only`() {
        val saved =
            listOf(
                stored(OCT, ProjectionMethod.Weighted, 100L),
                stored(NOV, ProjectionMethod.Linear, 300L),
                stored(DEC, ProjectionMethod.Weighted, 400L),
                StoredProjection("bad", ProjectionMethod.Weighted, 1L, 1L, 1L, "x"),
            )
        val actual = listOf(MonthTotal(OCT, 120L), MonthTotal(NOV, 280L))

        assertEquals(
            listOf(AccuracyRow(OCT, ProjectionMethod.Weighted, 100L, 120L)),
            ProjectionRecords.accuracy(saved, actual, before = NOV),
        )
        assertEquals(
            listOf(
                AccuracyRow(OCT, ProjectionMethod.Weighted, 100L, 120L),
                AccuracyRow(NOV, ProjectionMethod.Linear, 300L, 280L),
            ),
            ProjectionRecords.accuracy(saved, actual, before = DEC),
        )
    }

    @Test
    fun `accuracy keeps the last twelve rows`() {
        val months = (0L until 14L).map { OCT.minusMonths(it) }.reversed()
        val saved = months.map { stored(it, ProjectionMethod.Weighted, 10L) }
        val actual = months.map { MonthTotal(it, 12L) }

        val rows = ProjectionRecords.accuracy(saved, actual, before = NOV)

        assertEquals(ProjectionRecords.ACCURACY_LIMIT, rows.size)
        assertEquals(months.takeLast(ProjectionRecords.ACCURACY_LIMIT), rows.map { it.month })
    }
}
