package com.wineff.akonmoney.ui.feature.history

import androidx.lifecycle.SavedStateHandle
import app.cash.turbine.test
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.TagFilterState
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.report.UnusualDayRule
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.format.DayLabel
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.state.LoadState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import java.io.ByteArrayInputStream
import java.io.ObjectInputStream
import java.time.Clock
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val CLOCK = Clock.fixed(Instant.parse("2026-11-14T15:00:00Z"), ZoneOffset.UTC)
private val TODAY = LocalDate.of(2026, 11, 14)

private val SAMPLE =
    listOf(
        expense(1, "2026-11-14", 18_900, "Jollibee lunch", FOOD, time = "12:20:00"),
        expense(2, "2026-11-14", 24_500, "Grab to office", TRANSPORT, time = "08:05:00"),
        expense(3, "2026-11-14", 8_600, "7-Eleven coffee", COFFEE, time = "07:40:00"),
        expense(4, "2026-11-13", 112_875, "SM Supermarket", FOOD, time = "18:42:00"),
        expense(5, "2026-11-13", 9_500, "Carinderia", FOOD, time = "12:05:00"),
        expense(6, "2026-11-13", 500_000, "To GCash savings", SAVINGS, time = "09:00:00"),
        expense(7, "2026-11-12", 30_000, "MRT load", TRANSPORT, time = "07:55:00"),
        expense(8, "2026-10-20", 40_000, "Groceries", FOOD),
        expense(9, "2026-10-05", 20_000, "Bus", TRANSPORT),
    )

private const val MALFORMED_SETTING = "synthetic malformed setting"
private const val SAVED_FILTER_V3 =
    "rO0ABXNyADVjb20ud2luZWZmLmFrb25tb25leS51aS5mZWF0dXJlLmhpc3RvcnkuSGlzdG9yeUZpbHRlcgAAAAAAAAADAgAMTAAK" +
        "ZHJpbGxTdGVwc3QAEExqYXZhL3V0aWwvTGlzdDtMAA1leGNsdWRlVGFnSWRzcQB+AAFMAARmcm9tdAAVTGphdmEvdGltZS9Mb2Nh" +
        "bERhdGU7TAANZ3JvdXBPdmVycmlkZXQAN0xjb20vd2luZWZmL2Frb25tb25leS91aS9mZWF0dXJlL2hpc3RvcnkvVGltZWxpbmVH" +
        "cm91cDtMAA1pbmNsdWRlVGFnSWRzcQB+AAFMAA5tYXhBbW91bnRNaW5vcnQAEExqYXZhL2xhbmcvTG9uZztMAA5taW5BbW91bnRN" +
        "aW5vcnEAfgAETAAGcGVyaW9kdAAwTGNvbS93aW5lZmYvYWtvbm1vbmV5L3VpL2ZlYXR1cmUvaGlzdG9yeS9QZXJpb2Q7TAAGc2Vh" +
        "cmNodAASTGphdmEvbGFuZy9TdHJpbmc7TAAEc29ydHQAL0xjb20vd2luZWZmL2Frb25tb25leS9kb21haW4vbW9kZWwvRXhwZW5z" +
        "ZVNvcnQ7TAACdG9xAH4AAkwACHdlZWtkYXlzcQB+AAF4cHNyABxrb3RsaW4uY29sbGVjdGlvbnMuRW1wdHlMaXN0mW/H0KfgYDIC" +
        "AAB4cHNyABNqYXZhLnV0aWwuQXJyYXlMaXN0eIHSHZnHYZ0DAAFJAARzaXpleHAAAAABdwQAAAABc3IADmphdmEubGFuZy5Mb25n" +
        "O4vkkMyPI98CAAFKAAV2YWx1ZXhyABBqYXZhLmxhbmcuTnVtYmVyhqyVHQuU4IsCAAB4cAAAAAAAAAADeHBwc3EAfgALAAAAAncE" +
        "AAAAAnNxAH4ADQAAAAAAAAABc3EAfgANAAAAAAAAAAR4cHB+cgAuY29tLndpbmVmZi5ha29ubW9uZXkudWkuZmVhdHVyZS5oaXN0" +
        "b3J5LlBlcmlvZAAAAAAAAAAAEgAAeHIADmphdmEubGFuZy5FbnVtAAAAAAAAAAASAAB4cHQACVRoaXNNb250aHB+cgAtY29tLndp" +
        "bmVmZi5ha29ubW9uZXkuZG9tYWluLm1vZGVsLkV4cGVuc2VTb3J0AAAAAAAAAAASAAB4cQB+ABR0AAZOZXdlc3RwcQB+AAo="

class HistoryViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private var expenses = FakeExpenseRepository(SAMPLE)
    private val preferences = FakePreferencesRepository()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(dispatcher)

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a refused grouping write reports a save failure instead of crashing`() = runTest(dispatcher) {
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setHistoryGroup(group: HistoryGroup): Unit =
                    throw DomainError.Storage(MALFORMED_SETTING)
            }
        val viewModel =
            HistoryViewModel(
                SavedStateHandle(),
                expenses,
                FakeTagRepository(),
                FakeCurrencyRepository(),
                refusing,
                CLOCK,
                FakeUsuallyNextRepository(),
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.setGroup(HistoryGroup.Week)
            advanceUntilIdle()
            assertEquals(HistoryEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `a refused last-page write reports a save failure instead of crashing`() = runTest(dispatcher) {
        preferences.setHistoryStartLastViewed()
        val refusing =
            object : PreferencesRepository by preferences {
                override suspend fun setHistoryLastPage(page: HistoryPage): Unit =
                    throw DomainError.Storage(MALFORMED_SETTING)
            }
        val viewModel =
            HistoryViewModel(
                SavedStateHandle(),
                expenses,
                FakeTagRepository(),
                FakeCurrencyRepository(),
                refusing,
                CLOCK,
                FakeUsuallyNextRepository(),
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()

        viewModel.events.test {
            viewModel.onPageShown(HistoryPage.Months)
            advanceUntilIdle()
            assertEquals(HistoryEvent.SaveFailed(ErrorCode.StorageFailed), awaitItem())
        }
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    @Test
    fun `a core error shows the error state and retry loads the screen again`() = runTest(dispatcher) {
        val failure = FailureSwitch()
        val fake = FakeCurrencyRepository()
        val currency =
            object : CurrencyRepository by fake {
                override fun mainCurrency(): Flow<Currency> = failure.guard(fake.mainCurrency())
            }
        val viewModel =
            HistoryViewModel(
                SavedStateHandle(),
                expenses,
                FakeTagRepository(),
                currency,
                preferences,
                CLOCK,
                FakeUsuallyNextRepository(),
            )
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        assertEquals(LoadState.Error, viewModel.state.value.load)

        failure.failing = false
        viewModel.retry()
        advanceUntilIdle()
        assertEquals(LoadState.Content, viewModel.state.value.load)
    }

    private fun viewModel(handle: SavedStateHandle = SavedStateHandle()) = HistoryViewModel(
        handle,
        expenses,
        FakeTagRepository(),
        FakeCurrencyRepository(),
        preferences,
        CLOCK,
        FakeUsuallyNextRepository(),
    )

    private fun TestScope.started(handle: SavedStateHandle = SavedStateHandle()): HistoryViewModel {
        val viewModel = viewModel(handle)
        backgroundScope.launch { viewModel.state.collect {} }
        advanceUntilIdle()
        return viewModel
    }

    private fun HistoryState.rowIds(): List<Long> = entries.filterIsInstance<TimelineEntry.Row>().map { it.item.id }

    private fun HistoryState.days(): List<TimelineEntry.Day> = entries.filterIsInstance<TimelineEntry.Day>()

    private fun HistoryState.summaries(): List<SummaryRow> = entries.filterIsInstance<TimelineEntry.Summary>().map {
        it.row
    }

    @Test
    fun `groups rows by local day with day totals that leave transfers out`() = runTest(dispatcher) {
        val state = started().state.value

        assertEquals(LoadState.Content, state.load)
        assertEquals(9L, state.total)
        assertEquals(listOf(1L, 2, 3, 4, 5, 6, 7, 8, 9), state.rowIds())
        val days = state.days()
        assertEquals(DayLabel.Today, days[0].label)
        assertEquals("₱520", days[0].total)
        assertEquals(DayLabel.Yesterday, days[1].label)
        assertEquals("₱1,223.75", days[1].total)
        assertEquals(TODAY.minusDays(2), days[2].date)
        assertIs<TimelineEntry.Day>(state.entries.first())
        val transfer = state.entries.filterIsInstance<TimelineEntry.Row>().first { it.item.id == 6L }.item
        assertTrue(transfer.isTransfer)
        assertEquals("₱2,044", state.monthTotals[YearMonth.of(2026, 11)])
    }

    @Test
    fun `pages load on demand until every match is shown`() = runTest(dispatcher) {
        expenses =
            FakeExpenseRepository(
                (1L..250L).map { id ->
                    expense(id, TODAY.minusDays(id % 30).toString(), 1_000, "Row $id", FOOD)
                },
            )
        val viewModel = started()
        assertEquals(HistoryConstants.PAGE_SIZE, viewModel.state.value.rowIds().size)
        assertTrue(viewModel.state.value.canLoadMore)

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(2 * HistoryConstants.PAGE_SIZE, viewModel.state.value.rowIds().size)

        viewModel.loadMore()
        advanceUntilIdle()
        assertEquals(250, viewModel.state.value.rowIds().size)
        assertFalse(viewModel.state.value.canLoadMore)
        assertTrue(expenses.queries.all { it.pageSize <= HistoryConstants.PAGE_SIZE })
    }

    @Test
    fun `search matches notes and tag names`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setSearch("grab")
        advanceUntilIdle()
        assertEquals(listOf(2L), viewModel.state.value.rowIds())

        viewModel.setSearch("coffee")
        advanceUntilIdle()
        assertEquals(listOf(3L), viewModel.state.value.rowIds())

        viewModel.setSearch(null)
        advanceUntilIdle()
        assertEquals(9, viewModel.state.value.rowIds().size)
    }

    @Test
    fun `search waits for typing to pause before querying`() = runTest(dispatcher) {
        val viewModel = started()
        val searched = { expenses.queries.mapNotNull { it.search }.distinct() }

        viewModel.setSearch("g")
        advanceTimeBy(HistoryConstants.SEARCH_DEBOUNCE_MILLIS / 2)
        viewModel.setSearch("gr")
        advanceTimeBy(HistoryConstants.SEARCH_DEBOUNCE_MILLIS / 2)
        viewModel.setSearch("grab")
        advanceTimeBy(HistoryConstants.SEARCH_DEBOUNCE_MILLIS - 1)
        runCurrent()
        assertEquals("grab", viewModel.state.value.filter.search)
        assertTrue(searched().isEmpty())
        assertEquals(9, viewModel.state.value.rowIds().size)

        advanceTimeBy(1)
        runCurrent()
        assertEquals(listOf("grab"), searched())
        assertEquals(listOf(2L), viewModel.state.value.rowIds())

        viewModel.setSearch(null)
        runCurrent()
        assertEquals(9, viewModel.state.value.rowIds().size)
    }

    @Test
    fun `tapping a tag cycles only these, hide these and off`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(TagFilterState.Include, viewModel.state.value.filter.tagState(FOOD.id))
        assertEquals(listOf(1L, 4, 5, 8), viewModel.state.value.rowIds())
        assertEquals(listOf(ActiveFilter.Include(listOf(FOOD))), viewModel.state.value.activeFilters)

        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(TagFilterState.Exclude, viewModel.state.value.filter.tagState(FOOD.id))
        assertEquals(listOf(2L, 3, 6, 7, 9), viewModel.state.value.rowIds())

        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(TagFilterState.Off, viewModel.state.value.filter.tagState(FOOD.id))
        assertEquals(9, viewModel.state.value.rowIds().size)
        assertTrue(viewModel.state.value.activeFilters.isEmpty())
    }

    @Test
    fun `periods narrow the dates`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setPeriod(Period.ThisMonth)
        advanceUntilIdle()
        assertEquals(listOf(1L, 2, 3, 4, 5, 6, 7), viewModel.state.value.rowIds())

        viewModel.setPeriod(Period.LastMonth)
        advanceUntilIdle()
        assertEquals(listOf(8L, 9), viewModel.state.value.rowIds())

        viewModel.setCustomRange(TODAY, TODAY.minusDays(1))
        advanceUntilIdle()
        assertEquals(listOf(1L, 2, 3, 4, 5, 6), viewModel.state.value.rowIds())
        assertEquals(
            ActiveFilter.Dates(Period.Custom, TODAY.minusDays(1), TODAY),
            viewModel.state.value.activeFilters.single(),
        )
    }

    @Test
    fun `the amount range is inclusive and shows as a chip`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setAmount(20_000, 30_000)
        advanceUntilIdle()

        assertEquals(listOf(2L, 7, 9), viewModel.state.value.rowIds())
        assertEquals(listOf(ActiveFilter.Amount("₱200", "₱300")), viewModel.state.value.activeFilters)
        assertEquals(500_000L, viewModel.state.value.options.maxAmountMinor)
    }

    @Test
    fun `sorting by amount drops the day groups`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.setSort(ExpenseSort.HighestAmount)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertTrue(state.days().isEmpty())
        assertEquals(listOf(6L, 4, 8, 7, 2, 9, 1, 5, 3), state.rowIds())
        assertEquals(listOf(ActiveFilter.Sorted(ExpenseSort.HighestAmount)), state.activeFilters)
    }

    @Test
    fun `chips remove one filter and reset clears all but the search`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.setSearch("o")
        viewModel.setPeriod(Period.ThisMonth)
        viewModel.cycleTag(FOOD.id)
        viewModel.cycleTag(SAVINGS.id)
        viewModel.cycleTag(SAVINGS.id)
        viewModel.setAmount(1_000, null)
        advanceUntilIdle()
        assertEquals(
            listOf("period", "include", "exclude", "amount"),
            viewModel.state.value.activeFilters.map { it.key },
        )

        viewModel.remove(viewModel.state.value.activeFilters.first { it is ActiveFilter.Include })
        advanceUntilIdle()
        assertEquals(listOf("period", "exclude", "amount"), viewModel.state.value.activeFilters.map { it.key })

        viewModel.resetFilters()
        advanceUntilIdle()
        assertEquals(HistoryFilter(search = "o"), viewModel.state.value.filter)
        assertTrue(viewModel.state.value.activeFilters.isEmpty())
    }

    @Test
    fun `filters survive a new view model on the same saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.cycleTag(TRANSPORT.id)
        first.setPeriod(Period.ThisMonth)
        advanceUntilIdle()

        val second = started(handle)

        assertEquals(listOf(2L, 7), second.state.value.rowIds())
        assertEquals(TagFilterState.Include, second.state.value.filter.tagState(TRANSPORT.id))
    }

    @Test
    fun `multi-select shows the count and total and retags in one call`() = runTest(dispatcher) {
        val viewModel = started()
        val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }

        viewModel.toggleSelection(rows.first { it.id == 1L })
        viewModel.toggleSelection(rows.first { it.id == 2L })
        advanceUntilIdle()
        val selection = requireNotNull(viewModel.state.value.selection)
        assertEquals(2, selection.count)
        assertEquals("₱434", selection.total)
        assertEquals(listOf(FOOD, TRANSPORT), selection.tags)

        viewModel.openAddTags()
        advanceUntilIdle()
        assertEquals(HistoryDialog.AddTags, viewModel.state.value.dialog)
        viewModel.pickerToggle(COFFEE.id)
        viewModel.confirmTags()
        advanceUntilIdle()

        assertEquals(listOf(Triple(listOf(1L, 2L), listOf(COFFEE.id), emptyList<Long>())), expenses.retags)
        assertNull(viewModel.state.value.selection)
        assertNull(viewModel.state.value.dialog)
        val retagged = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().filter { it.item.id <= 2 }
        assertTrue(retagged.all { row -> COFFEE in row.item.tags })
    }

    @Test
    fun `remove tags takes the picked tag off every selected row`() = runTest(dispatcher) {
        val viewModel = started()
        val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }
        viewModel.toggleSelection(rows.first { it.id == 1L })
        viewModel.toggleSelection(rows.first { it.id == 4L })
        viewModel.openRemoveTags()
        viewModel.pickerToggle(FOOD.id)
        viewModel.confirmTags()
        advanceUntilIdle()

        assertEquals(listOf(Triple(listOf(1L, 4L), emptyList<Long>(), listOf(FOOD.id))), expenses.retags)
    }

    private fun TestScope.withSelection(
        vararg ids: Long,
        handle: SavedStateHandle = SavedStateHandle(),
    ): HistoryViewModel {
        val viewModel = started(handle)
        val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }
        ids.forEach { id -> viewModel.toggleSelection(rows.first { it.id == id }) }
        advanceUntilIdle()
        return viewModel
    }

    @Test
    fun `bulk add tags applies every picked tag in one call and clears the selection`() = runTest(dispatcher) {
        val viewModel = withSelection(1, 2)

        viewModel.openAddTags()
        advanceUntilIdle()
        val picker = requireNotNull(viewModel.state.value.tagPicker)
        assertEquals(ALL_TAGS.toSet(), picker.groups.flatMap { it.tags }.toSet())
        assertEquals(TagPickerState(emptyList()), picker.state)
        viewModel.pickerToggle(COFFEE.id)
        viewModel.pickerToggle(SAVINGS.id)
        advanceUntilIdle()
        assertEquals(listOf(COFFEE.id, SAVINGS.id), viewModel.state.value.tagPicker?.state?.selected)
        viewModel.confirmTags()
        advanceUntilIdle()

        assertEquals(listOf(Triple(listOf(1L, 2L), listOf(COFFEE.id, SAVINGS.id), emptyList<Long>())), expenses.retags)
        assertNull(viewModel.state.value.selection)
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.state.value.tagPicker)
    }

    @Test
    fun `dismissing the bulk tag picker changes nothing`() = runTest(dispatcher) {
        val viewModel = withSelection(1, 2)

        viewModel.openAddTags()
        viewModel.pickerToggle(COFFEE.id)
        viewModel.pickerToggle(SAVINGS.id)
        viewModel.dismissDialog()
        advanceUntilIdle()

        assertTrue(expenses.retags.isEmpty())
        assertEquals(setOf(1L, 2L), viewModel.state.value.selection?.ids)
        assertNull(viewModel.state.value.dialog)
        assertNull(viewModel.state.value.tagPicker)

        viewModel.openAddTags()
        advanceUntilIdle()
        assertEquals(TagPickerState(emptyList()), viewModel.state.value.tagPicker?.state)
    }

    @Test
    fun `the remove picker offers only tags present on the selection`() = runTest(dispatcher) {
        val viewModel = withSelection(1, 2, 4)

        viewModel.openRemoveTags()
        advanceUntilIdle()

        assertEquals(HistoryDialog.RemoveTags, viewModel.state.value.dialog)
        val groups = requireNotNull(viewModel.state.value.tagPicker).groups
        assertEquals(listOf("Food", "Other"), groups.map { it.category })
        assertEquals(listOf(FOOD, TRANSPORT), groups.flatMap { it.tags })
    }

    @Test
    fun `bulk remove takes every picked tag off in one call`() = runTest(dispatcher) {
        val viewModel = withSelection(1, 2, 4)

        viewModel.openRemoveTags()
        viewModel.pickerToggle(TRANSPORT.id)
        viewModel.pickerToggle(FOOD.id)
        viewModel.confirmTags()
        advanceUntilIdle()

        assertEquals(
            listOf(Triple(listOf(1L, 2L, 4L), emptyList<Long>(), listOf(TRANSPORT.id, FOOD.id))),
            expenses.retags,
        )
        assertNull(viewModel.state.value.selection)
        assertNull(viewModel.state.value.tagPicker)
    }

    @Test
    fun `the bulk tag picker survives a new view model on the same saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = withSelection(1, 2, handle = handle)
        first.openRemoveTags()
        first.pickerToggle(TRANSPORT.id)
        first.pickerQuery("tra")
        first.pickerCategory("Other")
        advanceUntilIdle()

        val second = started(handle)

        assertEquals(HistoryDialog.RemoveTags, second.state.value.dialog)
        assertEquals(TagPickerState(listOf(TRANSPORT.id), "tra", "Other"), second.state.value.tagPicker?.state)
        assertEquals(listOf(FOOD, TRANSPORT), second.state.value.tagPicker?.groups?.flatMap { it.tags })
        second.pickerRemove(TRANSPORT.id)
        second.pickerToggle(FOOD.id)
        second.confirmTags()
        advanceUntilIdle()
        assertEquals(listOf(Triple(listOf(1L, 2L), emptyList<Long>(), listOf(FOOD.id))), expenses.retags)
    }

    @Test
    fun `deleting a selection deletes at once without asking and hands every row over for undo`() =
        runTest(dispatcher) {
            val viewModel = started()
            val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }
            viewModel.toggleSelection(rows.first { it.id == 1L })
            viewModel.toggleSelection(rows.first { it.id == 3L })
            viewModel.toggleSelection(rows.first { it.id == 5L })

            viewModel.events.test {
                viewModel.deleteSelected()
                advanceUntilIdle()
                assertNull(viewModel.state.value.dialog)

                val deleted = assertIs<HistoryEvent.Deleted>(awaitItem()).expenses
                assertEquals(listOf(1L, 3L, 5L), deleted.map(Expense::id))
            }
            assertEquals(listOf(listOf(1L, 3L, 5L)), expenses.bulkDeletes)
            assertEquals(listOf(2L, 4, 6, 7, 8, 9), viewModel.state.value.rowIds())
            assertNull(viewModel.state.value.selection)
        }

    @Test
    fun `undo of a bulk delete brings every row back`() = runTest(dispatcher) {
        val viewModel = started()
        val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }
        listOf(2L, 4L).forEach { id -> viewModel.toggleSelection(rows.first { it.id == id }) }

        viewModel.events.test {
            viewModel.deleteSelected()
            advanceUntilIdle()
            val deleted = assertIs<HistoryEvent.Deleted>(awaitItem()).expenses
            expenses.restoreMany(deleted)
            advanceUntilIdle()
        }

        val notes = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item.note }
        assertEquals(9, notes.size)
        assertTrue(notes.containsAll(listOf("Grab to office", "SM Supermarket")))
    }

    @Test
    fun `a failed bulk delete keeps every row and reports the error`() = runTest(dispatcher) {
        val viewModel = started()
        val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }
        viewModel.toggleSelection(rows.first { it.id == 1L })
        expenses.failNextBulkDelete = true

        viewModel.events.test {
            viewModel.deleteSelected()
            advanceUntilIdle()
            assertEquals(HistoryEvent.Error(ErrorCode.NotFound), awaitItem())
        }
        assertEquals(9, viewModel.state.value.rowIds().size)
    }

    @Test
    fun `a swipe deletes one row and offers it for undo`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.events.test {
            viewModel.delete(7)
            advanceUntilIdle()
            assertEquals(listOf(7L), assertIs<HistoryEvent.Deleted>(awaitItem()).expenses.map { it.id })
        }
        assertFalse(7L in viewModel.state.value.rowIds())
    }

    @Test
    fun `dragging the fast scroller loads every match so the thumb covers the whole history`() = runTest(dispatcher) {
        expenses =
            FakeExpenseRepository(
                (1L..450L).map { id ->
                    expense(id, TODAY.minusDays(id % 60).toString(), 1_000, "Row $id", FOOD)
                },
            )
        val viewModel = started()
        assertEquals(HistoryConstants.PAGE_SIZE, viewModel.state.value.rowIds().size)

        viewModel.loadAll()
        advanceUntilIdle()

        assertEquals(450, viewModel.state.value.rowIds().size)
        assertFalse(viewModel.state.value.canLoadMore)
        assertTrue(expenses.queries.all { it.pageSize <= HistoryConstants.PAGE_SIZE })
    }

    @Test
    fun `a row skipped by a rebase keeps its own currency and stays out of the selection total`() =
        runTest(dispatcher) {
            val usd = Currency("USD", "$", 2, true)
            val converted = expense(1, TODAY.toString(), 100_000, "Converted", FOOD).copy(
                mainAmountMinor = 1_567,
                mainCurrency = usd,
            )
            val skipped = expense(2, TODAY.toString(), -1, "Skipped", FOOD, time = "08:00:00")
            expenses = FakeExpenseRepository(listOf(converted, skipped))
            val fake = FakeCurrencyRepository()
            val dollars =
                object : CurrencyRepository by fake {
                    override fun mainCurrency(): Flow<Currency> = flowOf(usd)
                }
            val viewModel =
                HistoryViewModel(
                    SavedStateHandle(),
                    expenses,
                    FakeTagRepository(),
                    dollars,
                    preferences,
                    CLOCK,
                    FakeUsuallyNextRepository(),
                )
            backgroundScope.launch { viewModel.state.collect {} }
            advanceUntilIdle()
            val rows = viewModel.state.value.entries.filterIsInstance<TimelineEntry.Row>().map { it.item }

            assertEquals(mapOf(1L to "$15.67", 2L to "\u2212₱0.01"), rows.associate { it.id to it.amount })
            rows.forEach(viewModel::toggleSelection)
            advanceUntilIdle()
            assertEquals("$15.67", viewModel.state.value.selection?.total)
            viewModel.clearSelection()
            viewModel.selectAll()
            advanceUntilIdle()
            assertEquals(2, viewModel.state.value.selection?.count)
            assertEquals("$15.67", viewModel.state.value.selection?.total)
        }

    @Test
    fun `select all picks every match, not only the loaded page`() = runTest(dispatcher) {
        expenses =
            FakeExpenseRepository((1L..150L).map { id -> expense(id, TODAY.toString(), 100, "Row $id", FOOD) })
        val viewModel = started()
        assertEquals(HistoryConstants.PAGE_SIZE, viewModel.state.value.rowIds().size)

        viewModel.selectAll()
        advanceUntilIdle()

        assertEquals(150, viewModel.state.value.selection?.count)
        assertEquals("₱150", viewModel.state.value.selection?.total)
    }

    @Test
    fun `months list newest first with totals, counts, change and day bars`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(unusualDays = UnusualDayRule(factor = 2.0, maxPerMonth = 2))
        expenses.curves.value =
            listOf(
                sampleCurve(YearMonth.of(2026, 10), listOf(60_000), TODAY),
                sampleCurve(YearMonth.of(2026, 11), listOf(204_400), TODAY, normalDaily = 10_000, change = 9.22),
            )
        val months = started().state.value.months

        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 10)), months.map { it.month })
        val november = months[0]
        assertTrue(november.isCurrent)
        assertEquals("₱2,044", november.total)
        assertEquals(7, november.count)
        assertEquals(Trend.Up, november.trend)
        assertEquals("+922%", november.change)
        assertEquals(30, november.bars.size)
        assertTrue(november.bars.first { it.date == TODAY.minusDays(1) }.isHigh)
        assertTrue(november.bars.first { it.date == TODAY.plusDays(1) }.isFuture)
        assertEquals(1f, november.bars.first { it.date == TODAY.minusDays(1) }.fraction)
        val october = months[1]
        assertFalse(october.isCurrent)
        assertEquals("₱600", october.total)
        assertEquals(2, october.count)
        assertNull(october.change)
    }

    @Test
    fun `month curves follow the History filter as of today`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(TODAY, expenses.curveCalls.last().second)

        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()

        val (query, asOf) = expenses.curveCalls.last()
        assertEquals(listOf(FOOD.id), query.includeTagIds)
        assertEquals(TODAY, asOf)
    }

    @Test
    fun `tapping a month filters the timeline and switches to it`() = runTest(dispatcher) {
        val viewModel = started()

        viewModel.events.test {
            viewModel.showMonth(YearMonth.of(2026, 10))
            advanceUntilIdle()
            assertEquals(HistoryEvent.ShowTimeline, awaitItem())
            assertEquals(listOf(8L, 9), viewModel.state.value.rowIds())
            assertEquals(TimelineGroup.Timeline, viewModel.state.value.group)
            assertEquals(TimelineSummary("₱600", 2), viewModel.state.value.summary)
        }
    }

    @Test
    fun `summary grouping comes from preferences and summary taps step down with back undoing one`() =
        runTest(dispatcher) {
            preferences.prefs.value = Preferences(historyGroup = HistoryGroup.Month)
            val viewModel = started()
            viewModel.cycleTag(FOOD.id)
            advanceUntilIdle()
            val top = viewModel.state.value
            assertEquals(TimelineGroup.Month, top.group)
            assertEquals(listOf("include", "group"), top.activeFilters.map { it.key })
            assertTrue(top.rowIds().isEmpty())
            assertEquals(listOf("November 2026", "October 2026"), top.summaries().map { it.label })
            assertEquals(listOf("₱1,412.75", "₱400"), top.summaries().map { it.total })
            assertEquals(listOf(3, 1), top.summaries().map { it.count })
            assertEquals(TimelineSummary("₱1,812.75", 4), top.summary)

            viewModel.drillInto(TimelineGroup.Month, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))
            advanceUntilIdle()
            val month = viewModel.state.value
            assertEquals(TimelineGroup.Week, month.group)
            assertEquals(
                listOf(ActiveFilter.Dates(Period.Month, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 30))),
                month.activeFilters.filterIsInstance<ActiveFilter.Dates>(),
            )
            assertTrue(ActiveFilter.Grouped(TimelineGroup.Week) in month.activeFilters)
            assertEquals(LocalDate.of(2026, 11, 9), month.summaries().single().from)
            assertEquals("₱1,412.75", month.summaries().single().total)

            viewModel.drillInto(TimelineGroup.Week, LocalDate.of(2026, 11, 9), LocalDate.of(2026, 11, 15))
            advanceUntilIdle()
            assertEquals(listOf("Sat, Nov 14", "Fri, Nov 13"), viewModel.state.value.summaries().map { it.label })
            viewModel.drillInto(TimelineGroup.Day, LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 13))
            advanceUntilIdle()
            val day = viewModel.state.value
            assertEquals(TimelineGroup.Plain, day.group)
            assertTrue(day.days().isEmpty())
            assertTrue(day.summaries().isEmpty())
            assertEquals(listOf(4L, 5), day.rowIds())
            assertEquals(TimelineSummary("₱1,223.75", 2), day.summary)

            viewModel.drillBack()
            advanceUntilIdle()
            assertEquals(TimelineGroup.Day, viewModel.state.value.group)
            assertEquals(Period.Week, viewModel.state.value.filter.period)
            viewModel.remove(viewModel.state.value.activeFilters.first { it is ActiveFilter.Dates })
            advanceUntilIdle()
            assertEquals(TimelineGroup.Week, viewModel.state.value.group)
            viewModel.drillBack()
            advanceUntilIdle()
            assertEquals(HistoryFilter(includeTagIds = listOf(FOOD.id)), viewModel.state.value.filter)
            assertEquals(TimelineGroup.Month, viewModel.state.value.group)
        }

    @Test
    fun `summaries respect search and amount filters and leave transfers out of totals`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(historyGroup = HistoryGroup.Day)
        val viewModel = started()
        assertEquals("₱1,223.75", viewModel.state.value.summaries().first { it.from == TODAY.minusDays(1) }.total)
        assertEquals(3, viewModel.state.value.summaries().first { it.from == TODAY.minusDays(1) }.count)

        viewModel.setAmount(50_000, null)
        advanceUntilIdle()
        assertEquals(listOf(TODAY.minusDays(1)), viewModel.state.value.summaries().map { it.from })
        assertEquals("₱1,128.75", viewModel.state.value.summaries().single().total)
    }

    @Test
    fun `the group control and the grouped chip write the remembered grouping`() = runTest(dispatcher) {
        val viewModel = started()
        assertEquals(TimelineGroup.Timeline, viewModel.state.value.group)
        assertNull(viewModel.state.value.summary)
        viewModel.setGroup(HistoryGroup.Week)
        advanceUntilIdle()
        assertEquals(HistoryGroup.Week, preferences.prefs.value.historyGroup)
        assertEquals(TimelineGroup.Week, viewModel.state.value.group)

        viewModel.remove(ActiveFilter.Grouped(TimelineGroup.Week))
        advanceUntilIdle()
        assertEquals(HistoryGroup.None, preferences.prefs.value.historyGroup)
        assertEquals(TimelineGroup.Timeline, viewModel.state.value.group)

        viewModel.showMonth(YearMonth.of(2026, 11))
        advanceUntilIdle()
        assertEquals(TimelineGroup.Timeline, viewModel.state.value.group)
        viewModel.setSort(ExpenseSort.HighestAmount)
        advanceUntilIdle()
        assertEquals(TimelineGroup.Plain, viewModel.state.value.group)
    }

    @Test
    fun `a drill survives a new view model on the same saved state`() = runTest(dispatcher) {
        val handle = SavedStateHandle()
        val first = started(handle)
        first.drillInto(TimelineGroup.Timeline, TODAY, TODAY)
        advanceUntilIdle()

        val restored = started(handle)
        assertEquals(TimelineGroup.Plain, restored.state.value.group)
        restored.drillBack()
        advanceUntilIdle()
        assertEquals(HistoryFilter(), restored.state.value.filter)
    }

    @Test
    fun `a day range combines its totals and expenses inside the month card and survives in saved state`() =
        runTest(dispatcher) {
            val handle = SavedStateHandle()
            val viewModel = started(handle)
            val november = YearMonth.of(2026, 11)
            val range = DayRange(LocalDate.of(2026, 11, 12), LocalDate.of(2026, 11, 13))
            viewModel.selectRange(november, range)
            advanceUntilIdle()

            val months = viewModel.state.value.months
            val days = checkNotNull(months[0].selectedDays)
            assertEquals(range, days.range)
            assertEquals(listOf(LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 12)), days.days)
            assertEquals("₱1,523.75", days.total)
            assertEquals(listOf(4L, 5, 6, 7), days.items.map { it.id })
            assertEquals(range, months[0].range)
            assertNull(months[1].selectedDays)
            assertNull(months[1].range)
            assertEquals(listOf(1L, 2, 3, 4, 5, 6, 7, 8, 9), viewModel.state.value.rowIds())
            assertEquals(days, started(handle).state.value.months[0].selectedDays)
            assertEquals(range, started(handle).state.value.months[0].range)

            viewModel.selectRange(november, null)
            advanceUntilIdle()
            assertNull(viewModel.state.value.months[0].selectedDays)
            assertNull(viewModel.state.value.months[0].range)
        }

    @Test
    fun `a range keeps only its own days and never future ones`() = runTest(dispatcher) {
        val viewModel = started()
        val range = DayRange(LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 30))
        viewModel.selectRange(YearMonth.of(2026, 11), range)
        advanceUntilIdle()

        val days = checkNotNull(viewModel.state.value.months[0].selectedDays)
        assertEquals(listOf(LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 13)), days.days)
        assertTrue(days.items.none { it.date == LocalDate.of(2026, 11, 12) })
        assertTrue(days.items.isNotEmpty())
    }

    @Test
    fun `a selection in another month replaces the earlier one`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.selectRange(YearMonth.of(2026, 11), DayRange(LocalDate.of(2026, 11, 13), LocalDate.of(2026, 11, 13)))
        viewModel.selectRange(YearMonth.of(2026, 10), DayRange(LocalDate.of(2026, 10, 20), LocalDate.of(2026, 10, 20)))
        advanceUntilIdle()

        val months = viewModel.state.value.months
        assertNull(months[0].selectedDays)
        assertEquals(listOf(8L), checkNotNull(months[1].selectedDays).items.map { it.id })
    }

    @Test
    fun `the start page comes from preferences and the filter tag field lists the chosen tags`() = runTest(dispatcher) {
        preferences.prefs.value = Preferences(historyStartPage = HistoryPage.Months)
        val viewModel = started()
        viewModel.cycleTag(COFFEE.id)
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(HistoryPage.Months, state.startPage)
        assertEquals(listOf(COFFEE), state.options.includeTags)
        assertEquals(emptyList(), state.options.excludeTags)
        assertEquals(listOf("Food", "Banking", "Other"), state.options.groups.map { it.category })
    }

    @Test
    fun `the filter picker cycles a tag through only and hide and its chip turns it off`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.openFilter()
        viewModel.openFilterTags()
        viewModel.filterTagsQuery("fo")
        viewModel.filterTagsCategory("Food")
        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(HistoryDialog.FilterTags("fo", "Food"), viewModel.state.value.dialog)
        assertEquals(listOf(FOOD), viewModel.state.value.options.includeTags)
        assertEquals(setOf(1L, 4L, 5L, 8L), viewModel.state.value.rowIds().toSet())

        viewModel.cycleTag(FOOD.id)
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.options.includeTags)
        assertEquals(listOf(FOOD), viewModel.state.value.options.excludeTags)
        assertEquals(setOf(2L, 3L, 6L, 7L, 9L), viewModel.state.value.rowIds().toSet())

        viewModel.removeFilterTag(FOOD.id)
        viewModel.closeFilterTags()
        advanceUntilIdle()
        assertEquals(emptyList(), viewModel.state.value.options.excludeTags)
        assertEquals(HistoryDialog.Filter, viewModel.state.value.dialog)
        assertEquals(SAMPLE.size, viewModel.state.value.rowIds().size)
    }

    @Test
    fun `a filter saved before the picker loads its shown and hidden tags unchanged`() = runTest(dispatcher) {
        val bytes = Base64.getDecoder().decode(SAVED_FILTER_V3)
        val saved = ObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() } as HistoryFilter
        val viewModel = started(SavedStateHandle(mapOf(HistoryConstants.FILTER_STATE_KEY to saved)))

        val state = viewModel.state.value
        assertEquals(Period.ThisMonth, state.filter.period)
        assertEquals(listOf(FOOD, COFFEE), state.options.includeTags)
        assertEquals(listOf(SAVINGS), state.options.excludeTags)
        assertEquals(
            mapOf(
                FOOD.id to TagFilterState.Include,
                COFFEE.id to TagFilterState.Include,
                SAVINGS.id to TagFilterState.Exclude,
            ),
            expenses.queries.last().tagFilters,
        )
    }

    @Test
    fun `red days follow the unusual day preference`() = runTest(dispatcher) {
        val viewModel = started()
        val dayBefore = TODAY.minusDays(1)
        assertFalse(viewModel.state.value.months[0].bars.first { it.date == dayBefore }.isHigh)

        preferences.setUnusualDayFactor(2.0)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.months[0].bars.first { it.date == dayBefore }.isHigh)

        preferences.setUnusualDayMax(0)
        advanceUntilIdle()
        assertTrue(viewModel.state.value.months.flatMap { it.bars }.none { it.isHigh })
    }

    @Test
    fun `last viewed opens the remembered page and remembers new pages only when chosen`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.onPageShown(HistoryPage.Months)
        advanceUntilIdle()
        assertEquals(HistoryPage.Timeline, preferences.prefs.value.historyLastPage)

        preferences.setHistoryStartLastViewed()
        advanceUntilIdle()
        viewModel.onPageShown(HistoryPage.Months)
        advanceUntilIdle()
        assertEquals(HistoryPage.Months, preferences.prefs.value.historyLastPage)
        assertEquals(HistoryPage.Months, started().state.value.startPage)
    }

    @Test
    fun `a seed from Insights replaces the filter and a weekday chip can be removed`() = runTest(dispatcher) {
        val viewModel = started()
        viewModel.applySeed(
            HistorySeed(
                tagIds = listOf(FOOD.id),
                from = LocalDate.of(2026, 11, 1),
                to = LocalDate.of(2026, 11, 30),
                weekdays = listOf(DayOfWeek.FRIDAY.value),
            ),
        )
        advanceUntilIdle()

        val state = viewModel.state.value
        assertEquals(listOf(4L, 5), state.rowIds())
        assertEquals(listOf(DayOfWeek.FRIDAY.value), expenses.queries.last().weekdays)
        val weekdays = state.activeFilters.filterIsInstance<ActiveFilter.Weekdays>().single()
        assertEquals(listOf(DayOfWeek.FRIDAY), weekdays.days)

        viewModel.remove(weekdays)
        advanceUntilIdle()
        assertEquals(listOf(1L, 4, 5), viewModel.state.value.rowIds())
    }
}
