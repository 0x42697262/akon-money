package com.wineff.akonmoney.ui.feature.scan.review

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.ScanNote
import com.wineff.akonmoney.domain.model.ScanPreview
import com.wineff.akonmoney.domain.model.ScanRowKind
import com.wineff.akonmoney.domain.model.ScanTotals
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.model.bestGroup
import com.wineff.akonmoney.domain.model.tagKind
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.domain.scan.ScanBatch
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
import com.wineff.akonmoney.ui.core.navigation.ScanSource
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
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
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
    private val thumbnails = mutableMapOf<String, ScanPreview>()
    private val batch = MutableStateFlow(restoreOrTake())
    private var dateTarget: String? = null
    private val selection = MutableStateFlow(savedState.get<ArrayList<Long>>(ScanConstants.SELECTION_KEY)?.toSet())
    private val dialog = MutableStateFlow<ReviewDialog?>(null)
    private val picker = MutableStateFlow<TagPickerState?>(null)
    private val highlighted = MutableStateFlow<Long?>(null)
    private val saving = MutableStateFlow(false)
    private val closed = MutableStateFlow(false)
    private val currencies = MutableStateFlow<List<Currency>>(emptyList())
    private val rateBook = ReviewRates(currency, { today }) { code -> eventChannel.send(ReviewEvent.Error(code)) }
    private val recent = MutableStateFlow<List<String>>(emptyList())
    private var undoSnapshot: SavedBatchReview? = null
    private val seededTimes = mutableMapOf<Long, LocalTime>()
    private var lastNotes: Map<Long, ScanNote> = emptyMap()
    private val eventChannel = Channel<ReviewEvent>(Channel.BUFFERED)
    private val sharedMax: Int = scans.sharedNoteMaxChars()
    private val dollars: List<String> = scans.dollarCodes()

    val events: Flow<ReviewEvent> = eventChannel.receiveAsFlow()

    private val today: LocalDate get() = LocalDate.now(clock)

    private val tagData = combine(tags.tags(), preferences.preferences()) { all, prefs ->
        ReviewTagData(all, tagGroups(all, prefs.categories), prefs.categories)
    }

    private val derivations =
        ReviewDerivations(batch, scans, rateBook, { today }) { code -> eventChannel.send(ReviewEvent.Error(code)) }
    private val notes: Flow<Map<Long, ScanNote>> = derivations.notes
    private val derived = derivations.derived
    private val ui =
        combine(selection, dialog, picker, highlighted, saving) { selected, open, pick, flash, busy ->
            ReviewUiFlags(selected, open, pick, flash, busy)
        }

    val state: StateFlow<ReviewState> =
        combine(batch, derived, ui, tagData, combine(currencies, settings.settings(), closed, recent, ::ReviewExtra)) {
                current,
                computed,
                flags,
                tagInfo,
                extra,
            ->
            if (current == null || current.photos.isEmpty()) {
                ReviewState(load = if (extra.closed) ReviewLoad.Closed else ReviewLoad.Gone)
            } else {
                ReviewStates.buildBatch(
                    BatchInputs(
                        current,
                        computed,
                        flags,
                        tagInfo,
                        extra.currencies,
                        sharedMax,
                        today,
                        CurrencyMenus(extra.recent, dollars),
                        thumbnails.toMap(),
                        extra.settings.layout,
                    ),
                ).copy(suggestTags = extra.settings.suggestTags)
            }
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ScanConstants.STOP_TIMEOUT_MILLIS),
            ReviewState(today = today),
        )

    init {
        markLostFollowUps()
        viewModelScope.launch { batch.collect { savedState[ScanConstants.REVIEW_KEY] = it } }
        viewModelScope.launch { session.batch.collect { followUps(it) } }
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
            batch.filterNotNull().map { current -> current.ready.flatMap { rateBook.keys(it) }.toSet() }
                .distinctUntilChanged().collect { keys ->
                    rateBook.resolve(keys)
                }
        }
    }

    private fun restoreOrTake(): SavedBatchReview? = savedState.get<SavedBatchReview>(ScanConstants.REVIEW_KEY)
        ?: session.takeBatch()?.let { photos ->
            photos.forEachIndexed { index, photo ->
                photo.thumbnail?.let {
                    thumbnails[SavedBatchReview.keyOf(SavedBatchReview.numberOf(photo, index))] = it
                }
            }
            SavedBatchReview.of(photos).mapReviews(::trimmed)
        }

    private fun trimmed(taken: SavedReview): SavedReview =
        taken.copy(sharedNote = taken.sharedNote.take(scans.sharedNoteMaxChars()))

    private fun markLostFollowUps() {
        val current = batch.value ?: return
        batch.value = current.withLostFollowUps(session.batch.value.photos.mapNotNull { it.target }.toSet())
    }

    private fun followUps(value: ScanBatch) {
        batch.update { latest -> latest?.withLostFollowUps(value.photos.mapNotNull { it.target }.toSet()) }
        val current = batch.value ?: return
        value.photos.filter { photo -> photo.target != null && current.photos.any { it.key == photo.target } }
            .forEach { photo ->
                val key = photo.target ?: return@forEach
                photo.thumbnail?.let { thumbnails[key] = it }
                batch.update { latest -> latest?.withFollowUp(key, photo, ::trimmed) }
                if (photo.settled) session.release(photo.id)
            }
    }

    private fun keyOrFirst(key: String?): String? = key ?: batch.value?.photos?.firstOrNull { it.review != null }?.key

    private fun reviewOf(key: String?): Pair<String, SavedReview>? {
        val target = keyOrFirst(key)
        return batch.value?.photos?.firstOrNull { it.key == target }?.review?.let { target.orEmpty() to it }
    }

    private fun sharedOf(current: SavedReview): String = sharedNoteOf(current)

    private fun change(undoable: Boolean = false, block: (SavedReview) -> SavedReview) =
        changeBatch(undoable) { it.mapReviews(block) }

    private fun changePhoto(key: String?, undoable: Boolean = false, block: (SavedReview) -> SavedReview) {
        val target = keyOrFirst(key) ?: return
        changeBatch(undoable) { it.mapReview(target, block) }
    }

    private fun changeBatch(undoable: Boolean = false, block: (SavedBatchReview) -> SavedBatchReview) {
        val current = batch.value ?: return
        val dropped = undoSnapshot
        undoSnapshot = if (undoable) current else null
        batch.value = block(current)
        dropped?.let(::releaseGone)
    }

    fun undoExpired() {
        val dropped = undoSnapshot ?: return
        undoSnapshot = null
        releaseGone(dropped)
    }

    private fun releaseGone(snapshot: SavedBatchReview) =
        snapshot.sessionIdsGoneFrom(batch.value, undoSnapshot).forEach(session::skip)

    fun undo() {
        val snapshot = undoSnapshot ?: return
        undoSnapshot = null
        batch.value = snapshot
    }

    fun openSharedNote(key: String? = null) = changePhoto(key) { it.copy(sharedNoteOpen = true) }

    fun setSharedNote(text: String, key: String? = null) =
        changePhoto(key) { it.copy(sharedNote = text.take(sharedMax), sharedNoteOpen = true) }

    fun removeSharedNote(key: String? = null) = changePhoto(key) { it.copy(sharedNote = "", sharedNoteOpen = false) }

    fun togglePhoto(key: String) = changeBatch {
        it.mapPhoto(key) { photo -> photo.copy(collapsed = !photo.collapsed) }
    }

    fun removePhoto(key: String) {
        val current = batch.value ?: return
        val photo = current.photos.firstOrNull { it.key == key }
        when {
            photo == null -> Unit

            current.photos.size == 1 -> discard()

            else -> {
                val rowIds = photo.review?.rows?.map { it.id }?.toSet().orEmpty()
                changeBatch(undoable = true) { it.withPhotos(it.photos.filterNot { item -> item.key == key }) }
                selection.update { selected -> selected?.let { it - rowIds } }
                send(ReviewEvent.Message(ReviewMessage.PhotoRemoved, photo.number))
            }
        }
    }

    fun retryPhoto(key: String) {
        val photo = batch.value?.photos?.firstOrNull { it.key == key && it.failure != null } ?: return
        val retried = photo.sessionId?.let { session.retry(it, key) }
        changeBatch { it.mapPhoto(key) { saved -> saved.copy(reading = retried != null, sessionId = retried) } }
        if (retried == null) send(ReviewEvent.Message(ReviewMessage.PhotoGone, photo.number))
    }

    fun retakePhoto(key: String) {
        val photo = batch.value?.photos?.firstOrNull { it.key == key } ?: return
        val source = if (photo.fromCamera) ScanSource.Camera else ScanSource.Gallery
        send(ReviewEvent.Navigate(Route.ScanCapture(source, key)))
    }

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

    fun openSetDate(key: String? = null) {
        dateTarget = key
        dialog.value = ReviewDialog.SetDate
    }

    fun pickDate() {
        dialog.value = ReviewDialog.PickDate
    }

    fun setToday() = setAllDates(today)

    fun setYesterday() = setAllDates(today.minusDays(1))

    fun setAllDates(date: LocalDate) {
        dialog.value = null
        val target = dateTarget
        dateTarget = null
        if (target == null) {
            change(undoable = true) { current -> current.mapRows { it.copy(date = date) } }
        } else {
            changePhoto(target, undoable = true) { current -> current.mapRows { it.copy(date = date) } }
        }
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
        if (batch.value?.photoOfRow(rowId) == null) return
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
        val current = batch.value
        val target = currencies.value.firstOrNull { it.code == code }
        if (ids.isEmpty() || current == null || target == null) return
        viewModelScope.launch {
            try {
                val changed =
                    current.ready.flatMap { it.rows }
                        .filter { it.id in ids && it.currencyCode != code }
                        .associate { row -> row.id to convertedAmount(row, target) }
                change { latest ->
                    latest.mapRows { row ->
                        when {
                            row.id !in ids -> row

                            row.currencyCode == code -> row.copy(
                                unsure = false,
                                inherited = false,
                                assumed = false,
                                unrated = false,
                            )

                            else -> changed[row.id]?.let { amount -> row.inCurrency(code, amount) } ?: row
                        }
                    }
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
        selection.value = batch.value?.ready?.flatMap { review -> review.rows.map { it.id } }?.toSet().orEmpty()
    }

    fun endSelection() {
        selection.value = null
    }

    fun openTags(rowId: Long) {
        val row = rowOf(rowId) ?: return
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

    fun addRow(key: String? = null) {
        val current = reviewOf(key)?.second ?: return
        val headerDate = current.rows.filter { it.saved }.map { it.date }.distinct().singleOrNull()
        val seed = ExpenseSeed(currencyCode = current.currencyCode, date = headerDate ?: today)
        send(ReviewEvent.Navigate(Route.AddExpense(seed, DraftTarget(current.requestKey))))
    }

    fun editRow(id: Long) {
        val current = batch.value?.photoOfRow(id)?.review ?: return
        val index = current.rows.indexOfFirst { it.id == id }
        val row = current.rows.getOrNull(index) ?: return
        val minor = currencyOf(row.currencyCode)
        val time = reviewTime(current, row, entryTime())
        seededTimes[id] = time
        val seed =
            ExpenseSeed(
                expression = ReviewStates.input(row.amountMinor, minor),
                currencyCode = row.currencyCode,
                date = row.date ?: today,
                time = time,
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
        val photo = batch.value?.photoOfRequest(result.target.requestKey) ?: return
        val rowId = result.target.rowId
        when {
            result.deleted && rowId != null -> deleteRow(rowId)
            rowId == null -> addDraftRow(photo.key, result)
            else -> updateDraftRow(rowId, result)
        }
    }

    private fun addDraftRow(key: String, result: DraftResult) {
        val current = reviewOf(key)?.second ?: return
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
        changePhoto(key) { it.copy(rows = ArrayList(it.rows + row), nextId = id + 1) }
        flash(id, ReviewMessage.RowAdded)
    }

    private fun updateDraftRow(id: Long, result: DraftResult) {
        val row = rowOf(id) ?: return
        val typed = result.seed.note.trim()
        val custom = if (typed == composedNote(row)) row.customNote else typed
        val seeded = seededTimes.remove(id)
        change { current -> current.mapRow(id) { it.merged(result, custom, seeded, today) } }
        flash(id, ReviewMessage.RowUpdated)
    }

    fun addLine(index: Int, key: String? = null) {
        val (target, current) = reviewOf(key) ?: return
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
        changePhoto(target) { it.copy(rows = ArrayList(it.rows + row), lines = ArrayList(lines), nextId = id + 1) }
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
        val byId = batch.value?.ready.orEmpty().flatMap { suggestionsFor(it) }.toMap()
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

    private suspend fun suggestionsFor(current: SavedReview): List<Pair<Long, List<TagSuggestion>>> {
        val missing = current.rows.filter { it.tagIds.isEmpty() && !it.dismissed }
        if (missing.isEmpty()) return emptyList()
        val queries = missing.map { TagQuery(it.ownNote, it.payee, it.kind.tagKind(current.confirmation)) }
        val found = scans.suggestTags(queries, current.storeName)
        return missing.mapIndexed { index, row ->
            row.id to found.getOrNull(index).orEmpty().bestGroup(charge = row.kind != ScanRowKind.Item)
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
        val row = rowOf(rowId) ?: return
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
                val payee = rowOf(open.rowId)?.payee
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
        val rows = batch.value?.ready?.flatMap { it.rows }
        if (rows.isNullOrEmpty()) discard() else dialog.value = ReviewDialog.Discard
    }

    fun discard() {
        dialog.value = null
        closed.value = true
        batch.value = null
        session.end()
        send(ReviewEvent.Close)
    }

    fun save() {
        val current = batch.value?.takeIf { !saving.value } ?: return
        val rows =
            current.ready.flatMap { review -> review.rows.filter { it.saved }.map { review to it } }
                .takeIf { it.isNotEmpty() } ?: return
        saving.value = true
        val entry = entryTime()
        viewModelScope.launch {
            try {
                val drafts = rows.map { (review, row) -> draftOf(review, row, entry) }
                val saved = scans.saveAll(drafts)
                closed.value = true
                batch.value = null
                session.end()
                eventChannel.send(ReviewEvent.Saved(saved))
            } catch (error: DomainError) {
                eventChannel.send(ReviewEvent.Error(error.code))
            } finally {
                saving.value = false
            }
        }
    }

    private suspend fun draftOf(current: SavedReview, row: SavedRow, entry: LocalTime): ExpenseDraft =
        reviewDraft(current, row, entry, scans, clock) { date -> rateBook.forSave(current, row, date) }

    private fun entryTime(): LocalTime = LocalTime.now(clock).truncatedTo(ChronoUnit.MINUTES)

    private fun composedNote(row: SavedRow): String = row.customNote ?: lastNotes[row.id]?.text ?: listOf(
        batch.value?.photoOfRow(row.id)?.review?.let(::sharedOf).orEmpty(),
        row.ownNote,
    ).filter { it.isNotBlank() }.joinToString(ScanConstants.NOTE_SEPARATOR)

    private fun rowOf(id: Long): SavedRow? = batch.value?.photoOfRow(id)?.review?.rows?.firstOrNull { it.id == id }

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
}

internal data class ReviewTagData(val all: List<Tag>, val groups: List<TagGroup>, val categories: List<String>)

private data class ReviewExtra(
    val currencies: List<Currency>,
    val settings: ScanSettings,
    val closed: Boolean,
    val recent: List<String>,
)

internal data class ReviewDerived(
    val notes: Map<Long, ScanNote>,
    val totalsByReview: Map<String, ScanTotals>,
    val duplicates: Map<Long, Expense>,
    val mains: Map<Long, Long?> = emptyMap(),
    val rates: Map<RateKey, ExchangeRate?> = emptyMap(),
    val batchTotals: ScanTotals? = null,
    val totals: ScanTotals? = null,
    val earlier: Map<Long, Int> = emptyMap(),
)

internal data class ReviewUiFlags(
    val selection: Set<Long>?,
    val dialog: ReviewDialog?,
    val picker: TagPickerState?,
    val highlighted: Long?,
    val saving: Boolean,
)
