package com.wineff.akonmoney.data.compare

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.report.TagComparisonRow
import com.wineff.akonmoney.ffi.TagComparisonOut
import com.wineff.akonmoney.ffi.TagComparisonRowOut
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals

private data class CompareCall(val tagIds: List<Long>, val from: String, val to: String, val zoneMinutes: Int)

private class CompareStore(val out: TagComparisonOut) : FakeStore() {
    val calls = mutableListOf<CompareCall>()

    override fun compareTags(tagIds: List<Long>, from: String, to: String, zoneMinutes: Int): TagComparisonOut {
        calls += CompareCall(tagIds, from, to, zoneMinutes)
        return out
    }
}

private fun comparisonOut() = TagComparisonOut(
    months = listOf("2026-10", "2026-11"),
    rows =
    listOf(
        TagComparisonRowOut(7, "Snacks", "#FF9500", 500.0, 2, 250.0, 83.5, listOf(0.0, 500.0)),
        TagComparisonRowOut(3, "Coffee", "#A2845E", 400.0, 2, 200.0, 66.8, listOf(100.0, 300.0)),
    ),
    grandTotal = 600.0,
)

class CompareRepositoryTest {
    @Test
    fun `the old compare-tags value reads and writes byte for byte`() {
        assertEquals(listOf(3L, 7L, 12L), CompareTagsCodec.decode("[3,7,12]"))
        assertEquals("[3,7,12]", CompareTagsCodec.encode(listOf(3L, 7L, 12L)))
        assertEquals("[]", CompareTagsCodec.encode(emptyList()))
    }

    @Test
    fun `a malformed compare-tags value reads as no tags like the old app`() {
        assertEquals(emptyList(), CompareTagsCodec.decode(null))
        assertEquals(emptyList(), CompareTagsCodec.decode("not json"))
        assertEquals(emptyList(), CompareTagsCodec.decode("""{"a":1}"""))
        assertEquals(emptyList(), CompareTagsCodec.decode("""[3,"7"]"""))
        assertEquals(listOf(3L, 7L), CompareTagsCodec.decode("[3,7,3]"))
    }

    @Test
    fun `the selection reads the old tag key and the period key, defaulting to all time`() = runTest {
        val store = CompareStore(comparisonOut())
        val repository = CompareRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        assertEquals(CompareSelection(emptyList(), InsightsPeriod(InsightsRange.All)), repository.selection().first())

        store.appState["akon-money:metrics:compare-tags:v1"] = "[7,3]"
        store.appState["akon-money:compare-period:v1"] = """{"range":"3-months","from":"","to":""}"""
        assertEquals(
            CompareSelection(listOf(7L, 3L), InsightsPeriod(InsightsRange.ThreeMonths)),
            repository.selection().first(),
        )
    }

    @Test
    fun `saving writes the tag ids and the period under their keys`() = runTest {
        val store = CompareStore(comparisonOut())
        val repository = CompareRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        val custom = InsightsPeriod(InsightsRange.Custom, LocalDate.parse("2026-01-01"), LocalDate.parse("2026-03-31"))

        repository.setTagIds(listOf(12L, 3L))
        repository.setPeriod(custom)

        assertEquals("[12,3]", store.appState[PreferenceKeys.COMPARE_TAGS])
        assertEquals(
            """{"range":"custom","from":"2026-01-01","to":"2026-03-31"}""",
            store.appState[PreferenceKeys.COMPARE_PERIOD],
        )
        assertEquals(CompareSelection(listOf(12L, 3L), custom), repository.selection().first())
    }

    @Test
    fun `the comparison runs in Rust over the range and maps every field`() = runTest {
        val store = CompareStore(comparisonOut())
        val repository = CompareRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        val all = repository.compare(listOf(7L, 3L), DateRange()).first()
        repository.compare(listOf(3L), DateRange(LocalDate.parse("2026-11-01"), LocalDate.parse("2026-11-30"))).first()

        assertEquals(
            listOf(
                CompareCall(listOf(7L, 3L), "", "", 480),
                CompareCall(listOf(3L), "2026-11-01", "2026-11-30", 480),
            ),
            store.calls,
        )
        assertEquals(
            TagComparison(
                months = listOf(YearMonth.parse("2026-10"), YearMonth.parse("2026-11")),
                rows =
                listOf(
                    TagComparisonRow(7, "Snacks", "#FF9500", 500.0, 2, 250.0, 83.5, listOf(0.0, 500.0)),
                    TagComparisonRow(3, "Coffee", "#A2845E", 400.0, 2, 200.0, 66.8, listOf(100.0, 300.0)),
                ),
                grandTotal = 600.0,
            ),
            all,
        )
    }

    @Test
    fun `no tags skips the engine`() = runTest {
        val store = CompareStore(comparisonOut())
        val repository = CompareRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))

        assertEquals(TagComparison.EMPTY, repository.compare(emptyList(), DateRange()).first())
        assertEquals(emptyList(), store.calls)
    }
}
