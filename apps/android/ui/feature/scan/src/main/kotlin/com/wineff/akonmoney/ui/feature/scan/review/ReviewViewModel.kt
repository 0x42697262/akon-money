package com.wineff.akonmoney.ui.feature.scan.review

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.ScanAmount
import com.wineff.akonmoney.domain.model.ScanDuplicateQuery
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.bestGroup
import com.wineff.akonmoney.domain.model.tagKind
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.scan.ScanRepository
import com.wineff.akonmoney.domain.scan.ScanSession
import com.wineff.akonmoney.domain.scan.ScanSettings
import com.wineff.akonmoney.domain.scan.ScanSettingsRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.navigation.Route
import com.wineff.akonmoney.ui.feature.scan.ScanConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

class ReviewViewModel(
    private val savedState: SavedStateHandle,
    private val session: ScanSession,
    private val scans: ScanRepository,
    private val settings: ScanSettingsRepository,
    private val tags: TagRepository,
    preferences: PreferencesRepository,
    private val currency: CurrencyRepository,
    private val clock: Clock,
) : ViewModel() {
    private val review = MutableStateFlow(restoreOrTake())
    private val selection = MutableStateFlow(savedState.get<ArrayList<Long>>(ScanConstants.SELECTION_KEY)?.toSet())
    private val dialog = MutableStateFlow<ReviewDialog?>(null)
    private val picker = MutableStateFlow<TagPickerState?>(null)
    private val highlighted = MutableStateFlow<Long?>(null)
    private val saving = MutableStateFlow(false)
    private val closed = MutableStateFlow(false)
    private val currencies = MutableStateFlow<List<Currency>>(emptyList())
    private val rates = MutableStateFlow<Map<RateKey, ExchangeRate?>>(emptyMap())
    private val recent = MutableStateFlow<List<String>>(emptyList())
    private var undoSnapshot: SavedReview? = null
    private var lastNotes: Map<Long, ScanNote> = emptyMap()
    private val eventChannel = Channel<ReviewEvent>(Channel.BUFFERED)
    private val sharedMax: Int = scans.sharedNoteMaxChars()
    private val dollars: List<String> = scans.dollarCodes()

    val events: Flow<ReviewEvent> = eventChannel.receiveAsFlow()

    private val today: LocalDate get() = LocalDate.now(clock)

    private val notes: Flow<Map<Long, ScanNote>> =
        review.filterNotNull()
            .map { current -> sharedOf(current) to current.rows.map { it.id to it.ownNote } }
            .distinctUntilChanged()
            .mapLatest { (shared, rows) ->
                val composed = scans.notes(shared, rows.map { it.second })
                rows.mapIndexed { index, row -> row.first to composed[index] }.toMap()
            }.onStart { emit(emptyMap()) }

    private val totals: Flow<ScanTotals?> =
        combine(review.filterNotNull(), rates) { current, known ->
            current.rows.filter { it.saved }.map { amountOf(current, it, known) } to current
        }
            .distinctUntilChanged { old, new -> old.first == new.first }
            .mapLatest<Pair<List<ScanAmount>, SavedReview>, ScanTotals?> { (amounts, current) ->
                scans.totals(amounts, current.currencyCode, current.totalMinor.takeIf { current.totalPrinted })
            }.onStart { emit(null) }

    private val conversions: Flow<Map<Long, Long?>> =
        combine(review.filterNotNull(), rates) { current, known ->
            current.rows.map { it.id to amountOf(current, it, known) } to current.currencyCode
        }
            .distinctUntilChanged()
            .mapLatest { (rows, page) ->
                val mains = scans.totals(rows.map { it.second }, page, null).rowMainMinor
                rows.mapIndexed { index, row -> row.first to mains.getOrNull(index) }.toMap()
            }.onStart { emit(emptyMap()) }

    private val duplicates =
        review.filterNotNull()
            .map { current -> duplicateQueries(current) }
            .distinctUntilChanged()
            .mapLatest { queries -> findDuplicates(queries) }
            .onStart { emit(emptyMap()) }

    private val tagData = combine(tags.tags(), preferences.preferences()) { all, prefs ->
        TagData(all, tagGroups(all, prefs.categories), prefs.categories)
    }

    private val derived = combine(notes, totals, duplicates, conversions, rates, ::Derived)
    private val ui =
        combine(selection, dialog, picker, highlighted, saving) { selected, open, pick, flash, busy ->
            UiFlags(selected, open, pick, flash, busy)
        }

    val state: StateFlow<ReviewState> =
        combine(review, derived, ui, tagData, combine(currencies, settings.settings(), closed, recent, ::Extra)) {
                current,
                computed,
                flags,
                tagInfo,
                extra,
            ->
            if (current == null) {
                ReviewState(load = if (extra.closed) ReviewLoad.Closed else ReviewLoad.Gone)
            } else {
                ReviewStates.build(
                    ReviewInputs(
                        current,
                        computed,
                        flags,
                        tagInfo.all,
                        tagInfo.groups,
                        tagInfo.categories,
                        extra.currencies,
                        sharedMax,
                        today,
                        CurrencyMenus(extra.recent, dollars),
                    ),
                ).copy(suggestTags = extra.settings.suggestTags)
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ScanConstants.STOP_TIMEOUT_MILLIS),
            ReviewState(today = today),
        )

    init {
        viewModelScope.launch { review.collect { savedState[ScanConstants.REVIEW_KEY] = it } }
        viewModelScope.launch { notes.collect { lastNotes = it } }
        viewModelScope.launch {
            selection.collect { savedState[ScanConstants.SELECTION_KEY] = it?.let { ids -> ArrayList(ids) } }
        }
        viewModelScope.launch {
            currencies.value =
                try {
                    currency.currencies()
                } catch (error: DomainError) {
                    eventChannel.send(ReviewEvent.Error(error.code))
                    emptyList()
                }
        }
        viewModelScope.launch {
            recent.value =
                try {
                    scans.recentCurrencies()
                } catch (error: DomainError) {
                    eventChannel.send(ReviewEvent.Error(error.code))
                    emptyList()
                }
        }
        viewModelScope.launch {
            review.filterNotNull().map { current -> rateKeys(current) }.distinctUntilChanged().collect { keys ->
                keys.filterNot { it in rates.value }.forEach { key -> rates.update { it + (key to lookUp(key)) } }
            }
        }
    }

    private fun rateKeys(current: SavedReview): Set<RateKey> = current.rows
        .filter { it.currencyCode != current.mainCurrency && it.exactRate == null && it.exchangeRate == null }
        .map { RateKey(it.currencyCode, it.date ?: today) }
        .toSet()

    private suspend fun lookUp(key: RateKey): ExchangeRate? = try {
        (currency.rateFor(key.code, key.date) as? RateResolution.Resolved)?.rate
    } catch (error: DomainError) {
        eventChannel.send(ReviewEvent.Error(error.code))
        null
    }

    private fun rateOf(current: SavedReview, row: SavedRow, known: Map<RateKey, ExchangeRate?>): ExchangeRate? {
        val date = row.date ?: today
        return when {
            row.currencyCode == current.mainCurrency -> null
            row.exactRate != null -> ExchangeRate(row.exactRate, RateOrigin.Manual, date)
            else -> row.exchangeRate ?: known[RateKey(row.currencyCode, date)]
        }
    }

    private fun amountOf(current: SavedReview, row: SavedRow, known: Map<RateKey, ExchangeRate?>) =
        ScanAmount(row.amountMinor, row.currencyCode, rateOf(current, row, known)?.rate, row.mainAmountMinor)

    private fun restoreOrTake(): SavedReview? = savedState.get<SavedReview>(ScanConstants.REVIEW_KEY)
        ?: session.take()?.let(SavedReview::of)?.let { taken ->
            taken.copy(sharedNote = taken.sharedNote.take(scans.sharedNoteMaxChars()))
        }

    private fun sharedOf(current: SavedReview): String = if (current.sharedNoteOpen) current.sharedNote.trim() else ""

    private fun duplicateQueries(current: SavedReview): List<Pair<Long, ScanDuplicateQuery>> = current.rows
        .filter { it.amountMinor > 0 }
        .map { row ->
            row.id to
                ScanDuplicateQuery(
                    amountMinor = row.amountMinor,
                    currencyCode = row.currencyCode,
                    date = row.date ?: today,
                    note = row.customNote ?: row.ownNote,
                    sharedNote = sharedOf(current).ifEmpty { null },
                )
        }

    private suspend fun findDuplicates(queries: List<Pair<Long, ScanDuplicateQuery>>) = if (queries.isEmpty()) {
        emptyMap()
    } else {
        try {
            scans.duplicates(queries.map { it.second }).associate { found ->
                queries[found.rowIndex].first to
                    found.expense
            }
        } catch (error: DomainError) {
            eventChannel.send(ReviewEvent.Error(error.code))
            emptyMap()
        }
    }

    private fun change(undoable: Boolean = false, block: (SavedReview) -> SavedReview) {
        val current = review.value ?: return
        undoSnapshot = if (undoable) current else null
        review.value = block(current)
    }

    fun undo() {
        val snapshot = undoSnapshot ?: return
        undoSnapshot = null
        review.value = snapshot
    }

    fun openSharedNote() = change { it.copy(sharedNoteOpen = true) }

    fun setSharedNote(text: String) = change { it.copy(sharedNote = text.take(sharedMax), sharedNoteOpen = true) }

    fun removeSharedNote() = change { it.copy(sharedNote = "", sharedNoteOpen = false) }

    fun toggleIncluded(id: Long) = change { current -> current.mapRow(id) { it.copy(included = !it.included) } }

    fun skipDuplicate(id: Long) = change { current ->
        current.mapRow(id) { it.copy(duplicate = DuplicateChoice.Skipped) }
    }

    fun keepDuplicate(id: Long) = change { current -> current.mapRow(id) { it.copy(duplicate = DuplicateChoice.Kept) } }

    fun skipAllDuplicates() {
        val open = state.value.rows.filter { it.duplicate?.choice == DuplicateChoice.Open }.map { it.id }.toSet()
        if (open.isEmpty()) return
        change(undoable = true) { current ->
            current.mapRows { if (it.id in open) it.copy(duplicate = DuplicateChoice.Skipped) else it }
        }
        send(ReviewEvent.Message(ReviewMessage.DuplicatesSkipped, open.size))
    }

    fun deleteRow(id: Long) {
        change(undoable = true) { current -> current.withRows(current.rows.filterNot { it.id == id }) }
        selection.update { selected -> selected?.let { it - id } }
        send(ReviewEvent.Message(ReviewMessage.RowDeleted))
    }

    fun openSetDate() {
        dialog.value = ReviewDialog.SetDate
    }

    fun pickDate() {
        dialog.value = ReviewDialog.PickDate
    }

    fun setToday() = setAllDates(today)

    fun setYesterday() = setAllDates(today.minusDays(1))

    fun setAllDates(date: LocalDate) {
        dialog.value = null
        change(undoable = true) { current -> current.mapRows { it.copy(date = date) } }
        send(ReviewEvent.Message(ReviewMessage.DatesSet, date = date))
    }

    fun openAdjust() {
        dialog.value = ReviewDialog.Adjust
    }

    fun dismissDialog() {
        dialog.value = null
        picker.value = null
    }

    fun openCurrencyMenu(rowId: Long) {
        if (review.value?.rows?.any { it.id == rowId } != true) return
        dialog.value = ReviewDialog.CurrencyMenu(rowId)
    }

    fun openCurrencyForSelection() {
        val ids = selection.value.orEmpty().toList()
        if (ids.isEmpty()) return
        dialog.value = ReviewDialog.SelectionCurrency(ids)
    }

    fun openAllCurrencies() {
        dialog.value = ReviewDialog.AllCurrencies(chosenRows() ?: return)
    }

    private fun chosenRows(): List<Long>? = when (val open = dialog.value) {
        is ReviewDialog.CurrencyMenu -> listOf(open.rowId)
        is ReviewDialog.SelectionCurrency -> open.rowIds
        is ReviewDialog.AllCurrencies -> open.rowIds
        else -> null
    }

    fun setCurrency(code: String) {
        val ids = chosenRows()?.toSet().orEmpty()
        val fromSelection = selection.value != null
        dialog.value = null
        val current = review.value
        val target = currencies.value.firstOrNull { it.code == code }
        if (ids.isEmpty() || current == null || target == null) return
        viewModelScope.launch {
            try {
                val changed =
                    current.rows.filter { it.id in ids }.associate { row -> row.id to convertedAmount(row, target) }
                change { latest ->
                    latest.mapRows { row -> changed[row.id]?.let { amount -> row.inCurrency(code, amount) } ?: row }
                }
                if (fromSelection) {
                    selection.value = null
                    eventChannel.send(ReviewEvent.Message(ReviewMessage.CurrencySet, ids.size))
                }
            } catch (error: DomainError) {
                eventChannel.send(ReviewEvent.Error(error.code))
            }
        }
    }

    private suspend fun convertedAmount(row: SavedRow, target: Currency): Long {
        val exponent = currencyOf(row.currencyCode)
        if (exponent == target.exponent) return row.amountMinor
        return currency.evaluateAmount(ReviewStates.input(row.amountMinor, exponent), target.code)
    }

    fun startSelection(id: Long? = null) {
        selection.value = setOfNotNull(id)
    }

    fun toggleSelection(id: Long) = selection.update { current ->
        current?.let { if (id in it) it - id else it + id }
    }

    fun selectAll() {
        selection.value = review.value?.rows?.map { it.id }?.toSet().orEmpty()
    }

    fun endSelection() {
        selection.value = null
    }

    fun openTags(rowId: Long) {
        val row = review.value?.rows?.firstOrNull { it.id == rowId } ?: return
        picker.value = TagPickerState(row.tagIds.toList())
        dialog.value = ReviewDialog.Tags(listOf(rowId))
    }

    fun openTagsForSelection() {
        val ids = selection.value.orEmpty().toList()
        if (ids.isEmpty()) return
        picker.value = TagPickerState(emptyList())
        dialog.value = ReviewDialog.Tags(ids)
    }

    fun pickerToggle(tagId: Long) = picker.update { it?.toggle(tagId) }

    fun pickerRemove(tagId: Long) = picker.update { it?.remove(tagId) }

    fun pickerQuery(query: String) = picker.update { it?.withQuery(query) }

    fun pickerCategory(category: String?) = picker.update { it?.withCategory(category) }

    fun confirmTags() {
        val open = dialog.value as? ReviewDialog.Tags ?: return
        val chosen = picker.value?.selected.orEmpty()
        val ids = open.rowIds.toSet()
        change { current ->
            current.mapRows {
                if (it.id in ids) it.copy(tagIds = ArrayList(chosen), suggested = false, reason = null) else it
            }
        }
        dismissDialog()
        if (selection.value != null) {
            selection.value = null
            send(ReviewEvent.Message(ReviewMessage.TagSet, ids.size))
        }
    }

    fun addRow() {
        val current = review.value ?: return
        val seed = ExpenseSeed(currencyCode = current.currencyCode, date = state.value.headerDate ?: today)
        send(ReviewEvent.Navigate(Route.AddExpense(seed, DraftTarget(current.requestKey))))
    }

    fun editRow(id: Long) {
        val current = review.value ?: return
        val index = current.rows.indexOfFirst { it.id == id }
        val row = current.rows.getOrNull(index) ?: return
        val minor = currencyOf(row.currencyCode)
        val seed =
            ExpenseSeed(
                expression = ReviewStates.input(row.amountMinor, minor),
                currencyCode = row.currencyCode,
                date = row.date ?: today,
                time = timeOf(current, row, entryTime()),
                tagIds = row.tagIds.toList(),
                note = composedNote(row),
            )
        send(
            ReviewEvent.Navigate(
                Route.NewExpenseForm(seed, DraftTarget(current.requestKey, id, index, current.rows.size)),
            ),
        )
    }

    fun onDraftResult(result: DraftResult) {
        val current = review.value ?: return
        if (result.target.requestKey != current.requestKey) return
        val rowId = result.target.rowId
        when {
            result.deleted && rowId != null -> deleteRow(rowId)
            rowId == null -> addDraftRow(result)
            else -> updateDraftRow(rowId, result)
        }
    }

    private fun addDraftRow(result: DraftResult) {
        val current = review.value ?: return
        val id = current.nextId
        val row =
            SavedRow(
                id = id,
                kind = ScanRowKind.Item,
                ownNote = result.seed.note.trim(),
                customNote = null,
                amountMinor = result.amountMinor,
                currencyCode = result.seed.currencyCode ?: current.currencyCode,
                date = result.seed.date,
                time = result.seed.time,
                tagIds = ArrayList(result.seed.tagIds),
                suggested = false,
                included = true,
                flags = ArrayList(),
            ).withRate(result.rate)
        change { it.copy(rows = ArrayList(it.rows + row), nextId = id + 1) }
        flash(id, ReviewMessage.RowAdded)
    }

    private fun updateDraftRow(id: Long, result: DraftResult) {
        val row = review.value?.rows?.firstOrNull { it.id == id } ?: return
        val typed = result.seed.note.trim()
        val custom = if (typed == composedNote(row)) row.customNote else typed
        change { current ->
            current.mapRow(id) {
                it.copy(
                    customNote = custom,
                    amountMinor = result.amountMinor,
                    currencyCode = result.seed.currencyCode ?: it.currencyCode,
                    date = result.seed.date ?: it.date,
                    time = result.seed.time ?: it.time,
                    tagIds = ArrayList(result.seed.tagIds),
                    suggested = it.suggested && result.seed.tagIds == it.tagIds.toList(),
                    included = true,
                ).withRate(result.rate)
            }
        }
        flash(id, ReviewMessage.RowUpdated)
    }

    fun addLine(index: Int) {
        val current = review.value ?: return
        val line = current.lines.getOrNull(index)?.takeIf { !it.added && it.amountMinor != 0L } ?: return
        val id = current.nextId
        val row =
            SavedRow(
                id = id,
                kind = ScanRowKind.Item,
                ownNote = line.label,
                customNote = null,
                amountMinor = if (line.amountMinor < 0) -line.amountMinor else line.amountMinor,
                currencyCode = current.currencyCode,
                date = current.date,
                time = current.time,
                tagIds = ArrayList(),
                suggested = false,
                included = true,
                flags = ArrayList(),
            )
        val lines = current.lines.mapIndexed { position, item ->
            if (position ==
                index
            ) {
                item.copy(added = true)
            } else {
                item
            }
        }
        change { it.copy(rows = ArrayList(it.rows + row), lines = ArrayList(lines), nextId = id + 1) }
        flash(id, ReviewMessage.LineAdded)
    }

    fun showUntagged() {
        val rows = state.value.rows
        val index = rows.indexOfFirst {
            it.included && it.duplicate?.choice != DuplicateChoice.Skipped &&
                it.tags.isEmpty()
        }
        if (index < 0) return
        send(ReviewEvent.ScrollTo(index))
        flash(rows[index].id, null)
    }

    fun setSuggestTags(enabled: Boolean) {
        viewModelScope.launch {
            try {
                settings.setSuggestTags(enabled)
                if (enabled) suggestMissing() else clearSuggestions()
            } catch (error: DomainError) {
                eventChannel.send(ReviewEvent.Error(error.code))
            }
        }
    }

    private suspend fun suggestMissing() {
        val current = review.value ?: return
        val missing = current.rows.filter { it.tagIds.isEmpty() && !it.dismissed }
        if (missing.isEmpty()) return
        val queries = missing.map { TagQuery(it.ownNote, it.payee, it.kind.tagKind(current.confirmation)) }
        val found = scans.suggestTags(queries, current.storeName)
        val byId =
            missing
                .mapIndexed { index, row ->
                    row.id to found.getOrNull(index).orEmpty().bestGroup(charge = row.kind != ScanRowKind.Item)
                }.toMap()
        change { latest ->
            latest.mapRows { row ->
                val best = byId[row.id].orEmpty()
                if (row.tagIds.isEmpty() && best.isNotEmpty()) {
                    row.copy(tagIds = ArrayList(best.map { it.tagId }), suggested = true, reason = best.first().reason)
                } else {
                    row
                }
            }
        }
    }

    private fun clearSuggestions() = change { current ->
        current.mapRows { if (it.suggested) it.copy(tagIds = ArrayList(), suggested = false, reason = null) else it }
    }

    fun acceptSuggestion(id: Long) = change { current ->
        current.mapRow(id) { it.copy(suggested = false, reason = null) }
    }

    fun dismissSuggestion(id: Long) = change { current ->
        current.mapRow(id) { it.copy(tagIds = ArrayList(), suggested = false, reason = null, dismissed = true) }
    }

    fun dismissSuggestedTag(id: Long, tagId: Long) = change { current ->
        current.mapRow(id) { row ->
            val left = row.tagIds.filterNot { it == tagId }
            when {
                !row.suggested -> row
                left.isEmpty() -> row.copy(tagIds = ArrayList(), suggested = false, reason = null, dismissed = true)
                else -> row.copy(tagIds = ArrayList(left))
            }
        }
    }

    fun removeTags(id: Long) = change { current ->
        current.mapRow(id) { it.copy(tagIds = ArrayList(), suggested = false, reason = null) }
    }

    fun openNewTag(rowId: Long) {
        val row = review.value?.rows?.firstOrNull { it.id == rowId } ?: return
        val category = state.value.categories.firstOrNull().orEmpty()
        dialog.value = ReviewDialog.NewTag(rowId, row.payee.orEmpty(), category)
    }

    fun setNewTagName(name: String) = dialog.update { open ->
        (open as? ReviewDialog.NewTag)?.copy(name = name) ?: open
    }

    fun setNewTagCategory(category: String) = dialog.update { open ->
        (open as? ReviewDialog.NewTag)?.copy(category = category) ?: open
    }

    fun createNewTag() {
        val open = dialog.value as? ReviewDialog.NewTag ?: return
        val name = open.name.trim().takeIf { it.isNotEmpty() } ?: return
        viewModelScope.launch {
            try {
                val siblings = tags.tags().first().filter { it.category == open.category }
                val transfers = siblings.isNotEmpty() && siblings.all { it.isTransfer }
                val color = siblings.firstOrNull()?.color ?: ScanConstants.NEW_TAG_COLOR
                val draft = TagDraft(name, color, open.category, transfers)
                val tag = tags.create(draft)
                val payee = review.value?.rows?.firstOrNull { it.id == open.rowId }?.payee
                change { current ->
                    current.mapRows { row ->
                        val samePayee =
                            payee != null && row.payee == payee && row.kind == ScanRowKind.Item &&
                                (row.tagIds.isEmpty() || row.suggested)
                        if (row.id == open.rowId || samePayee) {
                            row.copy(tagIds = arrayListOf(tag.id), suggested = false, reason = null)
                        } else {
                            row
                        }
                    }
                }
                dialog.value = null
                eventChannel.send(ReviewEvent.Message(ReviewMessage.TagCreated, name = tag.name))
            } catch (error: DomainError) {
                eventChannel.send(ReviewEvent.Error(error.code))
            }
        }
    }

    fun requestDiscard() {
        if (review.value?.rows.isNullOrEmpty()) discard() else dialog.value = ReviewDialog.Discard
    }

    fun discard() {
        dialog.value = null
        closed.value = true
        review.value = null
        send(ReviewEvent.Close)
    }

    fun save() {
        val current = review.value?.takeIf { !saving.value } ?: return
        val rows = current.rows.filter { it.saved }.takeIf { it.isNotEmpty() } ?: return
        saving.value = true
        val entry = entryTime()
        viewModelScope.launch {
            try {
                val drafts = rows.map { row -> draftOf(current, row, entry) }
                val saved = scans.saveAll(drafts)
                closed.value = true
                review.value = null
                eventChannel.send(ReviewEvent.Saved(saved))
            } catch (error: DomainError) {
                eventChannel.send(ReviewEvent.Error(error.code))
            } finally {
                saving.value = false
            }
        }
    }

    private suspend fun draftOf(current: SavedReview, row: SavedRow, entry: LocalTime): ExpenseDraft {
        val note = row.customNote ?: scans.notes(sharedOf(current), listOf(row.ownNote)).first().text
        val date = row.date ?: today
        val time = timeOf(current, row, entry)
        return ExpenseDraft(
            amount = DraftAmount.Minor(row.amountMinor),
            notes = note.trim(),
            spentAt = OffsetDateTime.of(date, time, clock.zone.rules.getOffset(date.atTime(time))),
            tagIds = row.tagIds.toList(),
            currencyCode = row.currencyCode,
            rate = saveRate(current, row, date),
        )
    }

    private suspend fun saveRate(current: SavedReview, row: SavedRow, date: LocalDate): ExchangeRate? {
        if (row.currencyCode == current.mainCurrency) return null
        val key = RateKey(row.currencyCode, date)
        val known =
            rateOf(current, row, rates.value) ?: lookUp(key)?.also { found -> rates.update { it + (key to found) } }
        return known ?: throw DomainError.Validation(ErrorCode.RateRequired(row.currencyCode), row.currencyCode)
    }

    private fun entryTime(): LocalTime = LocalTime.now(clock).truncatedTo(ChronoUnit.MINUTES)

    private fun timeOf(current: SavedReview, row: SavedRow, entry: LocalTime): LocalTime =
        row.time ?: current.time?.takeIf { row.date == current.date } ?: entry

    private fun composedNote(row: SavedRow): String = row.customNote ?: lastNotes[row.id]?.text ?: listOf(
        review.value?.let(::sharedOf).orEmpty(),
        row.ownNote,
    ).filter { it.isNotBlank() }.joinToString(ScanConstants.NOTE_SEPARATOR)

    private fun currencyOf(code: String): Int = currencies.value.firstOrNull { it.code == code }?.exponent
        ?: ScanConstants.DEFAULT_EXPONENT

    private fun flash(id: Long, message: ReviewMessage?) {
        highlighted.value = id
        message?.let { send(ReviewEvent.Message(it)) }
        viewModelScope.launch {
            delay(ScanConstants.HIGHLIGHT_MILLIS)
            highlighted.update { if (it == id) null else it }
        }
    }

    private fun send(event: ReviewEvent) {
        viewModelScope.launch { eventChannel.send(event) }
    }

    suspend fun awaitLoaded(): ReviewState = state.first { it.load != ReviewLoad.Loading }

    private data class TagData(val all: List<Tag>, val groups: List<TagGroup>, val categories: List<String>)

    private data class Extra(
        val currencies: List<Currency>,
        val settings: ScanSettings,
        val closed: Boolean,
        val recent: List<String>,
    )

    internal data class RateKey(val code: String, val date: LocalDate)

    internal data class Derived(
        val notes: Map<Long, ScanNote>,
        val totals: ScanTotals?,
        val duplicates: Map<Long, Expense>,
        val mains: Map<Long, Long?> = emptyMap(),
        val rates: Map<RateKey, ExchangeRate?> = emptyMap(),
    )

    internal data class UiFlags(
        val selection: Set<Long>?,
        val dialog: ReviewDialog?,
        val picker: TagPickerState?,
        val highlighted: Long?,
        val saving: Boolean,
    )
}
