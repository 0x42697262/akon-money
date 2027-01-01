package com.wineff.akonmoney.ui.feature.history

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.DomainConstants
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DaySummary
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.ExpenseSort
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.UsualNext
import com.wineff.akonmoney.domain.preferences.HistoryGroup
import com.wineff.akonmoney.domain.preferences.HistoryPage
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.WeekStart
import com.wineff.akonmoney.domain.report.MonthCurve
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.repository.UsuallyNextRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.SavedTagPicker
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.navigation.HistorySeed
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.catch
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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.Serializable
import java.time.Clock
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.YearMonth
import java.time.temporal.ChronoUnit

class HistoryViewModel(
    private val savedState: SavedStateHandle,
    private val expenses: ExpenseRepository,
    tags: TagRepository,
    private val currency: CurrencyRepository,
    private val preferences: PreferencesRepository,
    private val clock: Clock,
    private val usuallyNext: UsuallyNextRepository,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val filter: StateFlow<HistoryFilter> =
        savedState.getStateFlow(HistoryConstants.FILTER_STATE_KEY, HistoryFilter())
    private val pages: StateFlow<Int> = savedState.getStateFlow(HistoryConstants.PAGES_STATE_KEY, 1)
    private val selected: StateFlow<Map<Long, SelectedRow>> =
        savedState.getStateFlow(HistoryConstants.SELECTION_STATE_KEY, LinkedHashMap())
    private val dialog = MutableStateFlow<HistoryDialog?>(null)
    private val picker: StateFlow<SavedBulkPicker?> =
        savedState.getStateFlow(HistoryConstants.TAG_PICKER_STATE_KEY, null)
    private val eventChannel = Channel<HistoryEvent>(Channel.BUFFERED)
    private val loadRetry = LoadRetry()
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
    private val curves = query.flatMapLatest { expenses.monthCurves(it, today) }
    private val hasExpenses = expenses.expenses(ExpenseQuery(pageSize = 1)).map { it.total > 0 }
    private val maxAmount =
        expenses
            .expenses(ExpenseQuery(sort = ExpenseSort.HighestAmount, pageSize = 1))
            .map { page -> page.items.firstOrNull()?.mainAmountMinor ?: 0L }
    private val tagData = tags.tags()
    private val data = combine(loaded, summaries, currency.mainCurrency(), filter, curves, ::Data)
    private val meta = combine(hasExpenses, maxAmount, tagData, preferences.preferences(), ::Meta)
    private val daySelection =
        combine(
            savedState.getStateFlow<String?>(HistoryConstants.SELECTED_MONTH_STATE_KEY, null),
            savedState.getStateFlow<String?>(HistoryConstants.DAY_RANGE_STATE_KEY, null),
        ) { month, saved ->
            val range = saved?.let(::rangeOf)
            if (month == null || range == null) null else MonthSelection(YearMonth.parse(month), range)
        }
    private val dayExpenses =
        combine(filter, daySelection, summaries, ::Triple).flatMapLatest { (filter, chosen, days) ->
            val dates = chosen?.let { effectiveDays(it, days) }
            if (chosen == null || dates.isNullOrEmpty()) {
                flowOf(chosen?.let { SelectedExpenses(it, emptyList(), emptyList()) })
            } else {
                combine(
                    dates.map { day ->
                        expenses.expenses(
                            filter.withDay(day).toQuery(today).copy(pageSize = DomainConstants.MAX_PAGE_SIZE),
                        )
                    },
                ) { pages -> SelectedExpenses(chosen, dates, pages.flatMap { it.items }) }
            }
        }
    private val shownDialog =
        combine(dialog, picker) { open, bulk ->
            bulk?.let { if (it.removing) HistoryDialog.RemoveTags else HistoryDialog.AddTags } ?: open
        }
    private val ui = combine(selected, shownDialog, dayExpenses, picker, ::Ui)
    private val usualDay = MutableStateFlow(today)
    private val usualGone = MutableStateFlow<Set<String>>(emptySet())
    private var usualNow: List<UsualNext> = emptyList()
    private val usual =
        combine(
            usualDay.flatMapLatest { day ->
                usuallyNext.predictions(day).catch { emit(emptyList()) }.map { UsualToday(day, it) }
            },
            usualGone,
        ) { current, gone -> current.copy(found = current.found.filterNot { it.member in gone }) }
            .onEach { usualNow = it.found }

    val state: StateFlow<HistoryState> =
        combine(data, meta, ui, usual, ::buildState)
            .recoverLoad(loadRetry) { HistoryState(today = today, filter = filter.value, load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(HistoryConstants.STOP_TIMEOUT_MILLIS),
                HistoryState(today = today),
            )

    fun onPageShown(page: HistoryPage) {
        saving {
            val prefs = preferences.preferences().first()
            if (prefs.historyStartLastViewed && prefs.historyLastPage != page) preferences.setHistoryLastPage(page)
        }
    }

    private fun saving(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.SaveFailed(error.code))
            }
        }
    }

    fun loadMore() {
        if (loadedCount >= pages.value * HistoryConstants.PAGE_SIZE && loadedCount < matchingCount) {
            setPages(pages.value + 1)
        }
    }

    fun retry() = loadRetry.retry()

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
        setPicker(null)
    }

    fun cycleTag(tagId: Long) = updateFilter { it.cycleTag(tagId) }

    fun openFilterTags() {
        dialog.value = HistoryDialog.FilterTags()
    }

    fun closeFilterTags() {
        dialog.value = HistoryDialog.Filter
    }

    fun filterTagsQuery(query: String) = editFilterTags { it.copy(query = query) }

    fun filterTagsCategory(category: String?) = editFilterTags { it.copy(category = category) }

    fun removeFilterTag(tagId: Long) = updateFilter { it.withoutTag(tagId) }

    private fun editFilterTags(change: (HistoryDialog.FilterTags) -> HistoryDialog.FilterTags) {
        dialog.update { open -> if (open is HistoryDialog.FilterTags) change(open) else open }
    }

    fun setPeriod(period: Period) = updateFilter { it.withPeriod(period) }

    fun setCustomRange(from: LocalDate, to: LocalDate) =
        updateFilter { it.withPeriod(Period.Custom, minOf(from, to), maxOf(from, to)) }

    fun setAmount(min: Long?, max: Long?) = updateFilter { it.copy(minAmountMinor = min, maxAmountMinor = max) }

    fun setSort(sort: ExpenseSort) = updateFilter { it.copy(sort = sort) }

    fun resetFilters() = updateFilter { it.reset() }

    fun remove(active: ActiveFilter) {
        if (active is ActiveFilter.Grouped) saving { preferences.setHistoryGroup(HistoryGroup.None) }
        updateFilter { it.without(active) }
    }

    fun setGroup(group: HistoryGroup) {
        saving { preferences.setHistoryGroup(group) }
        updateFilter { it.copy(groupOverride = null) }
    }

    fun drillInto(kind: TimelineGroup, from: LocalDate, to: LocalDate) = updateFilter { it.drillInto(kind, from, to) }

    fun drillBack() = updateFilter { it.drillBack() ?: it }

    fun applySeed(seed: HistorySeed) = updateFilter { HistoryFilter.of(seed).copy(search = null) }

    fun showMonth(month: YearMonth) {
        updateFilter { it.withMonth(month) }
        viewModelScope.launch { eventChannel.send(HistoryEvent.ShowTimeline) }
    }

    fun selectRange(month: YearMonth, range: DayRange?) {
        savedState[HistoryConstants.SELECTED_MONTH_STATE_KEY] = range?.let { month.toString() }
        savedState[HistoryConstants.DAY_RANGE_STATE_KEY] =
            range?.let { it.start.toString() + HistoryConstants.DAY_RANGE_SEPARATOR + it.end }
    }

    fun clearRange() = selectRange(YearMonth.from(today), null)

    private fun rangeOf(saved: String): DayRange? {
        val parts = saved.split(HistoryConstants.DAY_RANGE_SEPARATOR)
        val start = parts.getOrNull(0)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val end = parts.getOrNull(1)?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return if (start == null || end == null) null else DayRange(minOf(start, end), maxOf(start, end))
    }

    private fun effectiveDays(chosen: MonthSelection, days: List<DaySummary>): List<LocalDate> = days
        .filter { YearMonth.from(it.date) == chosen.month && !it.date.isAfter(today) && it.date in chosen.range }
        .filter { it.spentMinor + it.transferMinor > 0 }
        .sortedByDescending { it.date }
        .map { it.date }

    fun toggleSelection(item: HistoryItem) {
        val current = selected.value
        setSelection(
            if (item.id in current) {
                current - item.id
            } else {
                current + (item.id to selectedRow(item.amountMinor, item.inMainCurrency, item.tags.map { it.id }))
            },
        )
    }

    fun selectAll() {
        viewModelScope.launch {
            try {
                val all = allMatching(filter.value.toQuery(today))
                val mainCode = currency.mainCurrency().first().code
                setSelection(
                    all.associate { expense ->
                        expense.id to
                            selectedRow(
                                expense.mainAmountMinor,
                                expense.mainCurrency.code == mainCode,
                                expense.tags.map { tag -> tag.id },
                            )
                    },
                )
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.code))
            }
        }
    }

    fun clearSelection() {
        setSelection(emptyMap())
    }

    fun openAddTags() = openPicker(removing = false)

    fun openRemoveTags() = openPicker(removing = true)

    private fun openPicker(removing: Boolean) {
        if (selected.value.isEmpty()) return
        dialog.value = null
        setPicker(SavedBulkPicker(removing, SavedTagPicker.of(TagPickerState(emptyList()))))
    }

    fun pickerToggle(tagId: Long) = editPicker { it.toggle(tagId) }

    fun pickerRemove(tagId: Long) = editPicker { it.remove(tagId) }

    fun pickerQuery(query: String) = editPicker { it.withQuery(query) }

    fun pickerCategory(category: String?) = editPicker { it.withCategory(category) }

    private fun editPicker(change: (TagPickerState) -> TagPickerState) {
        val bulk = picker.value ?: return
        setPicker(bulk.copy(picker = SavedTagPicker.of(change(bulk.picker.toState()))))
    }

    fun confirmTags() {
        val bulk = picker.value ?: return
        val ids = selected.value.keys.sorted()
        val picked = bulk.picker.toState().selected
        setPicker(null)
        if (ids.isEmpty() || picked.isEmpty()) return
        viewModelScope.launch {
            try {
                if (bulk.removing) {
                    expenses.retag(ids, emptyList(), picked)
                } else {
                    expenses.retag(ids, picked, emptyList())
                }
                setSelection(emptyMap())
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.code))
            }
        }
    }

    fun deleteSelected() {
        val ids = selected.value.keys.sorted()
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
                eventChannel.send(HistoryEvent.Error(error.code))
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

    private fun setPicker(bulk: SavedBulkPicker?) {
        savedState[HistoryConstants.TAG_PICKER_STATE_KEY] = bulk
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

    fun addUsual(member: String) {
        if (member in usualGone.value) return
        val found = usualNow.firstOrNull { it.member == member } ?: return
        val day = usualDay.value
        usualGone.update { it + member }
        viewModelScope.launch {
            try {
                val rate =
                    if (found.currency.code == currency.mainCurrency().first().code) {
                        null
                    } else {
                        when (val resolution = currency.rateFor(found.currency.code, day)) {
                            RateResolution.Same -> null

                            is RateResolution.Resolved -> resolution.rate

                            is RateResolution.NeedsManualRate -> {
                                usualGone.update { it - member }
                                eventChannel.send(HistoryEvent.OpenAdd(found.toSeed(day)))
                                return@launch
                            }
                        }
                    }
                expenses.create(
                    ExpenseDraft(
                        amount = DraftAmount.Minor(found.amountMinor),
                        notes = found.note,
                        spentAt = OffsetDateTime.now(clock).truncatedTo(ChronoUnit.SECONDS),
                        tagIds = found.tagIds,
                        currencyCode = found.currency.code,
                        rate = rate,
                    ),
                )
            } catch (error: DomainError) {
                usualGone.update { it - member }
                eventChannel.send(HistoryEvent.Error(error.code))
            }
        }
    }

    fun refreshDay() {
        val day = LocalDate.now(clock)
        if (day == usualDay.value) return
        usualGone.value = emptySet()
        usualDay.value = day
    }

    fun dismissUsual(member: String) {
        val found = usualNow.firstOrNull { it.member == member } ?: return
        usualGone.update { it + member }
        viewModelScope.launch {
            try {
                usuallyNext.dismiss(found, usualDay.value)
            } catch (error: DomainError) {
                eventChannel.send(HistoryEvent.Error(error.code))
            }
        }
    }

    fun openUsual(member: String) {
        val found = usualNow.firstOrNull { it.member == member } ?: return
        viewModelScope.launch { eventChannel.send(HistoryEvent.OpenAdd(found.toSeed(usualDay.value))) }
    }

    private fun buildState(data: Data, meta: Meta, ui: Ui, usual: UsualToday): HistoryState {
        val format = data.currency.format()
        val allTags = meta.tags
        val tagsById = allTags.associateBy { it.id }
        val day = ui.day
        val allGroups = tagGroups(allTags, meta.preferences.categories)
        val selection = selectionOf(ui.selection, tagsById, data.currency)
        val items = data.loaded.items.map { it.toItem(clock.zone, data.currency.code) }
        val group = data.filter.timelineGroup(meta.preferences.historyGroup)
        return HistoryState(
            today = today,
            load = LoadState.Content,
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
            monthCards(data.summaries, today, format, meta.preferences.unusualDays, data.curves).map { card ->
                if (day != null && day.chosen.month == card.month) {
                    card.copy(
                        range = day.chosen.range,
                        selectedDays = selectedDaysOf(day, data.summaries, data.currency),
                    )
                } else {
                    card
                }
            },
            options =
            FilterOptions(
                groups = allGroups,
                includeTags = data.filter.includeTagIds.mapNotNull(tagsById::get),
                excludeTags = data.filter.excludeTagIds.mapNotNull(tagsById::get),
                maxAmountMinor = meta.maxAmount,
                currency = format,
            ),
            selection = selection,
            dialog = ui.dialog,
            tagPicker = ui.picker?.let { bulkPickerOf(it, allGroups, selection, meta.preferences.categories) },
            usuallyNext =
            usual.found
                .takeIf { showsUsuallyNext(data.filter, group, selection != null) }
                .orEmpty()
                .map { it.toRow(tagsById) },
            usuallyNextDay = usual.day,
        )
    }

    private fun bulkPickerOf(
        bulk: SavedBulkPicker,
        allGroups: List<TagGroup>,
        selection: Selection?,
        categories: List<String>,
    ): BulkTagPicker {
        val groups = if (bulk.removing) tagGroups(selection?.tags.orEmpty(), categories) else allGroups
        return BulkTagPicker(groups, bulk.picker.toState())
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

    private fun selectedDaysOf(day: SelectedExpenses, summaries: List<DaySummary>, main: Currency): SelectedDays =
        day.days.let { days ->
            SelectedDays(
                range = day.chosen.range,
                days = days,
                total = formatMoney(
                    summaries.filter {
                        it.date in days
                    }.sumOf { it.spentMinor },
                    main.format(),
                    FractionMode.Auto,
                ),
                items = day.items.map { it.toItem(clock.zone, main.code) },
            )
        }

    private fun selectedRow(amountMinor: Long, inMainCurrency: Boolean, tagIds: List<Long>): SelectedRow =
        SelectedRow(if (inMainCurrency) amountMinor else 0L, tagIds)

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

    private data class SavedBulkPicker(val removing: Boolean, val picker: SavedTagPicker) : Serializable {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    private data class Ui(
        val selection: Map<Long, SelectedRow>,
        val dialog: HistoryDialog?,
        val day: SelectedExpenses?,
        val picker: SavedBulkPicker?,
    )

    private data class UsualToday(val day: LocalDate, val found: List<UsualNext>)

    private data class MonthSelection(val month: YearMonth, val range: DayRange)

    private data class SelectedExpenses(val chosen: MonthSelection, val days: List<LocalDate>, val items: List<Expense>)

    private data class Loaded(val items: List<Expense>, val total: Long)

    private data class Data(
        val loaded: Loaded,
        val summaries: List<DaySummary>,
        val currency: Currency,
        val filter: HistoryFilter,
        val curves: List<MonthCurve>,
    )

    private data class Meta(
        val hasExpenses: Boolean,
        val maxAmount: Long,
        val tags: List<Tag>,
        val preferences: Preferences,
    )
}
