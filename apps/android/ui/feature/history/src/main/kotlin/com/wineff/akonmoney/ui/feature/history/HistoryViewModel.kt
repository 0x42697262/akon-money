package com.wineff.akonmoney.ui.feature.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.Serializable
import java.time.Clock
import java.time.LocalDate
import java.time.YearMonth

class HistoryViewModel(
    private val savedState: SavedStateHandle,
    private val expenses: ExpenseRepository,
    tags: TagRepository,
    currency: CurrencyRepository,
    private val preferences: PreferencesRepository,
    private val clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val filter: StateFlow<HistoryFilter> =
        savedState.getStateFlow(HistoryConstants.FILTER_STATE_KEY, HistoryFilter())
    private val pages: StateFlow<Int> = savedState.getStateFlow(HistoryConstants.PAGES_STATE_KEY, 1)
    private val selected: StateFlow<Map<Long, SelectedRow>> =
        savedState.getStateFlow(HistoryConstants.SELECTION_STATE_KEY, LinkedHashMap())
    private val dialog = MutableStateFlow<HistoryDialog?>(null)
    private val eventChannel = Channel<HistoryEvent>(Channel.BUFFERED)
    private var loadedCount = 0
    private var matchingCount = 0L

    val events: Flow<HistoryEvent> = eventChannel.receiveAsFlow()

    private val search =
        filter
            .map { it.search }
            .distinctUntilChanged()
            .debounce { text -> if (text.isNullOrBlank()) 0L else HistoryConstants.SEARCH_DEBOUNCE_MILLIS }
    private val query =
        combine(filter, search) { filter, text -> filter.copy(search = text).toQuery(today) }.distinctUntilChanged()
    private val loaded =
        combine(query, pages, ::Pair)
            .flatMapLatest { (query, count) -> loadPages(query, count) }
            .onEach {
                loadedCount = it.items.size
                matchingCount = it.total
            }
    private val summaries = query.flatMapLatest { expenses.daySummaries(it) }
    private val hasExpenses = expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total > 0 }
    private val maxAmount =
        expenses
            .expenses(ExpenseQuery(sort = ExpenseSort.HighestAmount, pageSize = 1))
            .map { page -> page.items.firstOrNull()?.mainAmountMinor ?: 0L }
    private val tagData = combine(tags.tags(), tags.mostUsed(HistoryConstants.QUICK_TAGS), ::Pair)
    private val data = combine(loaded, summaries, currency.mainCurrency(), filter, ::Data)
    private val meta = combine(hasExpenses, maxAmount, tagData, preferences.preferences(), ::Meta)
    private val selectedDay =
        savedState.getStateFlow<String?>(HistoryConstants.SELECTED_DAY_STATE_KEY, null).map {
            it?.let(LocalDate::parse)
        }
    private val dayExpenses =
        combine(filter, selectedDay, ::Pair).flatMapLatest { (filter, day) ->
            if (day == null) {
                flowOf(null)
            } else {
                val query = filter.withDay(day).toQuery(today).copy(pageSize = DomainConstants.MAX_PAGE_SIZE)
                expenses.expenses(query).map { page -> day to page.items }
            }
        }
    private val ui = combine(selected, dialog, dayExpenses, ::Triple)

    val state: StateFlow<HistoryState> =
        combine(data, meta, ui) { data, meta, ui -> buildState(data, meta, ui.first, ui.second, ui.third) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(HistoryConstants.STOP_TIMEOUT_MILLIS),
                HistoryState(today = today),
            )

    fun onPageShown(page: HistoryPage) {
        viewModelScope.launch {
            val prefs = preferences.preferences().first()
            if (prefs.historyStartLastViewed && prefs.historyLastPage != page) preferences.setHistoryLastPage(page)
        }
    }

    fun loadMore() {
        if (loadedCount >= pages.value * HistoryConstants.PAGE_SIZE && loadedCount < matchingCount) {
            setPages(pages.value + 1)
        }
    }

    fun loadAll() {
        if (loadedCount >= matchingCount) return
        val needed = ((matchingCount + HistoryConstants.PAGE_SIZE - 1) / HistoryConstants.PAGE_SIZE).toInt()
        if (needed > pages.value) setPages(needed)
    }

    fun setSearch(text: String?) = updateFilter { it.copy(search = text) }

    fun openFilter() {
        dialog.value = HistoryDialog.Filter
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun cycleTag(tagId: Long) = updateFilter { it.cycleTag(tagId) }

    fun setPeriod(period: Period) = updateFilter { it.withPeriod(period) }

    fun setCustomRange(from: LocalDate, to: LocalDate) =
        updateFilter { it.withPeriod(Period.Custom, minOf(from, to), maxOf(from, to)) }

    fun setAmount(min: Long?, max: Long?) = updateFilter { it.copy(minAmountMinor = min, maxAmountMinor = max) }

    fun setSort(sort: ExpenseSort) = updateFilter { it.copy(sort = sort) }

    fun resetFilters() = updateFilter { it.reset() }

    fun remove(active: ActiveFilter) {
        if (active is ActiveFilter.Grouped) viewModelScope.launch { preferences.setHistoryGroup(HistoryGroup.None) }
        updateFilter { it.without(active) }
    }

    fun setGroup(group: HistoryGroup) {
        viewModelScope.launch { preferences.setHistoryGroup(group) }
        updateFilter { it.copy(groupOverride = null) }
    }

    fun drillInto(kind: TimelineGroup, from: LocalDate, to: LocalDate) = updateFilter { it.drillInto(kind, from, to) }

    fun drillBack() = updateFilter { it.drillBack() ?: it }

    fun applySeed(seed: HistorySeed) = updateFilter { HistoryFilter.of(seed).copy(search = null) }

    fun showMonth(month: YearMonth) {
        updateFilter { it.withMonth(month) }
        viewModelScope.launch { eventChannel.send(HistoryEvent.ShowTimeline) }
    }

    fun selectDay(day: LocalDate?) {
        savedState[HistoryConstants.SELECTED_DAY_STATE_KEY] = day?.toString()
    }

    fun toggleSelection(item: HistoryItem) {
        val current = selected.value
        setSelection(
            if (item.id in current) {
                current - item.id
            } else {
                current + (item.id to SelectedRow(item.amountMinor, item.tags.map { it.id }))
            },
        )
    }

    fun selectAll() {
        viewModelScope.launch {
            try {
                val all = allMatching(filter.value.toQuery(today))
                setSelection(all.associate { it.id to SelectedRow(it.mainAmountMinor, it.tags.map { tag -> tag.id }) })
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.message))
            }
        }
    }

    fun clearSelection() {
        setSelection(emptyMap())
    }

    fun openAddTags() {
        if (selected.value.isNotEmpty()) dialog.value = HistoryDialog.AddTags
    }

    fun openRemoveTags() {
        if (selected.value.isNotEmpty()) dialog.value = HistoryDialog.RemoveTags
    }

    fun askDelete() {
        val count = selected.value.size
        if (count > 0) dialog.value = HistoryDialog.ConfirmDelete(count)
    }

    fun applyTag(tagId: Long) {
        val ids = selected.value.keys.sorted()
        val removing = dialog.value == HistoryDialog.RemoveTags
        if (ids.isEmpty()) return
        dialog.value = null
        viewModelScope.launch {
            try {
                if (removing) {
                    expenses.retag(ids, emptyList(), listOf(tagId))
                } else {
                    expenses.retag(ids, listOf(tagId), emptyList())
                }
                setSelection(emptyMap())
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.message))
            }
        }
    }

    fun confirmDelete() {
        val ids = selected.value.keys.sorted()
        dialog.value = null
        if (ids.isEmpty()) return
        setSelection(emptyMap())
        deleteAll(ids)
    }

    fun delete(expenseId: Long) {
        setSelection(selected.value - expenseId)
        deleteAll(listOf(expenseId))
    }

    private fun deleteAll(ids: List<Long>) {
        viewModelScope.launch {
            try {
                val deleted = expenses.deleteMany(ids)
                if (deleted.isNotEmpty()) eventChannel.send(HistoryEvent.Deleted(deleted))
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.message))
            }
        }
    }

    private fun updateFilter(transform: (HistoryFilter) -> HistoryFilter) {
        val next = transform(filter.value)
        if (next == filter.value) return
        savedState[HistoryConstants.FILTER_STATE_KEY] = next
        setPages(1)
        setSelection(emptyMap())
    }

    private fun setPages(count: Int) {
        savedState[HistoryConstants.PAGES_STATE_KEY] = count
    }

    private fun setSelection(rows: Map<Long, SelectedRow>) {
        savedState[HistoryConstants.SELECTION_STATE_KEY] = LinkedHashMap(rows)
    }

    private fun loadPages(query: ExpenseQuery, count: Int): Flow<Loaded> =
        combine((0 until count).map { expenses.expenses(query.copy(page = it)) }) { results ->
            Loaded(results.flatMap { it.items }, results.first().total)
        }

    private suspend fun allMatching(query: ExpenseQuery): List<Expense> {
        val rows = mutableListOf<Expense>()
        var page = 0
        do {
            val result = expenses.expenses(query.copy(page = page, pageSize = DomainConstants.MAX_PAGE_SIZE)).first()
            rows += result.items
            page += 1
        } while (result.items.isNotEmpty() && rows.size < result.total)
        return rows
    }

    private fun buildState(
        data: Data,
        meta: Meta,
        selection: Map<Long, SelectedRow>,
        dialog: HistoryDialog?,
        day: Pair<LocalDate, List<Expense>>?,
    ): HistoryState {
        val format = data.currency.format()
        val (allTags, mostUsed) = meta.tags
        val tagsById = allTags.associateBy { it.id }
        val items = data.loaded.items.map { it.toItem(clock.zone, format) }
        val group = data.filter.timelineGroup(meta.preferences.historyGroup)
        return HistoryState(
            today = today,
            loading = false,
            hasExpenses = meta.hasExpenses,
            startPage = meta.preferences.historyOpensOn,
            showTransactionIds = meta.preferences.showTransactionIds,
            headerTapFilter = meta.preferences.headerTapFilter,
            group = group,
            filter = data.filter,
            activeFilters = activeFilters(data.filter, tagsById, format, group),
            summary = timelineSummary(data.summaries, format).takeIf {
                group.isSummary ||
                    data.filter.drillSteps.isNotEmpty()
            },
            entries = entriesOf(items, group, data, format, meta.preferences.weekStart),
            total = data.loaded.total,
            canLoadMore = !group.isSummary && items.size < data.loaded.total,
            monthTotals = monthTotals(data.summaries, format),
            months =
            monthCards(data.summaries, today, format, meta.preferences.unusualDays).map { card ->
                if (day != null && YearMonth.from(day.first) == card.month) {
                    card.copy(selectedDay = selectedDayOf(day, data.summaries, format))
                } else {
                    card
                }
            },
            options =
            FilterOptions(
                quickTags = quickTags(data.filter, mostUsed, allTags),
                groups = tagGroups(allTags, meta.preferences.categories),
                tagCount = allTags.size,
                maxAmountMinor = meta.maxAmount,
                currency = format,
            ),
            selection = selectionOf(selection, tagsById, data.currency),
            dialog = dialog,
        )
    }

    private fun entriesOf(
        items: List<HistoryItem>,
        group: TimelineGroup,
        data: Data,
        format: CurrencyFormat,
        weekStart: WeekStart,
    ): List<TimelineEntry> = if (group.isSummary) {
        summaryRows(
            data.summaries,
            group,
            today,
            format,
            weekStart,
            oldestFirst = data.filter.sort == ExpenseSort.Oldest,
        ).map(TimelineEntry::Summary)
    } else {
        timelineEntries(items, group, data.summaries.associateBy { it.date }, today, format, weekStart)
    }

    private fun selectedDayOf(
        day: Pair<LocalDate, List<Expense>>,
        summaries: List<DaySummary>,
        format: CurrencyFormat,
    ): SelectedDay = SelectedDay(
        date = day.first,
        total = formatMoney(
            summaries.firstOrNull {
                it.date == day.first
            }?.spentMinor ?: 0L,
            format,
            FractionMode.Auto,
        ),
        items = day.second.map { it.toItem(clock.zone, format) },
    )

    private fun selectionOf(rows: Map<Long, SelectedRow>, tags: Map<Long, Tag>, currency: Currency): Selection? {
        if (rows.isEmpty()) return null
        return Selection(
            count = rows.size,
            total = formatMoney(rows.values.sumOf { it.amountMinor }, currency.format(), FractionMode.Auto),
            ids = rows.keys,
            tags = rows.values.flatMap {
                it.tagIds
            }.distinct().mapNotNull { tags[it] }.sortedBy { it.name.lowercase() },
        )
    }

    private data class SelectedRow(val amountMinor: Long, val tagIds: List<Long>) : Serializable {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    private data class Loaded(val items: List<Expense>, val total: Long)

    private data class Data(
        val loaded: Loaded,
        val summaries: List<DaySummary>,
        val currency: Currency,
        val filter: HistoryFilter,
    )

    private data class Meta(
        val hasExpenses: Boolean,
        val maxAmount: Long,
        val tags: Pair<List<Tag>, List<Tag>>,
        val preferences: Preferences,
    )
}
