package com.wineff.akonmoney.ui.feature.editor.add

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.ExpenseQuery
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.format.minorToInput
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.Conversion
import com.wineff.akonmoney.ui.feature.editor.DateChoice
import com.wineff.akonmoney.ui.feature.editor.Draft
import com.wineff.akonmoney.ui.feature.editor.DraftViewModel
import com.wineff.akonmoney.ui.feature.editor.EditorConstants
import com.wineff.akonmoney.ui.feature.editor.EditorDialog
import com.wineff.akonmoney.ui.feature.editor.EditorEvent
import com.wineff.akonmoney.ui.feature.editor.ExpressionInput
import com.wineff.akonmoney.ui.feature.editor.KeypadKey
import com.wineff.akonmoney.ui.feature.editor.RateState
import com.wineff.akonmoney.ui.feature.editor.RepeatItem
import com.wineff.akonmoney.ui.feature.editor.repeatChipLabel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

@Immutable
data class AddState(
    val today: LocalDate,
    val load: LoadState = LoadState.Loading,
    val draft: Draft? = null,
    val main: Currency? = null,
    val amount: AmountPreview = AmountPreview.Empty,
    val showResult: Boolean = false,
    val rate: RateState = RateState.Same,
    val conversion: Conversion? = null,
    val dateChoice: DateChoice = DateChoice.Today,
    val chipTags: List<Tag> = emptyList(),
    val suggestedIds: Set<Long> = emptySet(),
    val tagGroups: List<TagGroup> = emptyList(),
    val currencies: List<Currency> = emptyList(),
    val recent: List<RepeatItem> = emptyList(),
    val canSave: Boolean = false,
    val saving: Boolean = false,
    val dialog: EditorDialog? = null,
    val draftMode: Boolean = false,
)

class AddViewModel(
    savedState: SavedStateHandle,
    private val seed: ExpenseSeed,
    private val expenses: ExpenseRepository,
    tags: TagRepository,
    currencyRepository: CurrencyRepository,
    preferences: PreferencesRepository,
    clock: Clock,
    private val target: DraftTarget? = null,
) : DraftViewModel(savedState, currencyRepository, clock) {
    private val allCurrencies = MutableStateFlow<List<Currency>>(emptyList())
    private val seededTags = seed.tagIds.isNotEmpty()
    private var tagsTouched: Boolean
        get() = savedState[EditorConstants.TAGS_TOUCHED_STATE_KEY] ?: seededTags
        set(value) {
            savedState[EditorConstants.TAGS_TOUCHED_STATE_KEY] = value
        }
    private val recentExpenses: StateFlow<List<Expense>> =
        expenses
            .expenses(ExpenseQuery(pageSize = EditorConstants.RECENT_LOOKBACK))
            .map { it.items }
            .recoverLoad(loadRetry) { error ->
                loadError.value = error
                emptyList()
            }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val tagData =
        preferences.preferences().map { it.mostUsedTagCount }.distinctUntilChanged().flatMapLatest { count ->
            combine(tags.mostUsed(count), tags.tags(), preferences.preferences()) { mostUsed, all, prefs ->
                TagData(count, mostUsed, all, tagGroups(all, prefs.categories))
            }
        }
    private val suggestions =
        noteSuggestions(tags).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val preview = combine(draft, amount, rate, mainCurrency, conversion, ::Preview)
    private val lists =
        combine(allCurrencies, recentExpenses, tagData, preferences.preferences(), suggestions, ::Lists)
    private val flags = combine(dialog, saving, loadError, ::Triple)

    val state: StateFlow<AddState> =
        combine(preview, lists, flags) { preview, lists, flags ->
            if (flags.third != null) return@combine AddState(today = today, load = LoadState.Error)
            val current = preview.draft ?: return@combine AddState(today = today)
            val main = preview.main
            val amount = preview.amount
            AddState(
                today = today,
                load = LoadState.Content,
                draft = current,
                main = main,
                amount = amount,
                showResult = ExpressionInput.hasOperator(current.expression) || current.currency.code != main.code,
                rate = preview.rate,
                conversion = preview.conversion,
                dateChoice = dateChoiceOf(current.date),
                chipTags = chipTags(current.tagIds, lists.tags, lists.suggestions),
                suggestedIds = lists.suggestions.map { it.tagId }.toSet(),
                tagGroups = lists.tags.groups,
                currencies =
                orderedCurrencies(main, lists.currencies, lists.recent, lists.prefs.addSheetCurrencies(main.code)),
                recent = repeatItems(lists.recent, lists.prefs.repeatLabel),
                canSave = amount is AmountPreview.Value && amount.minor > 0 && !flags.second,
                saving = flags.second,
                dialog = flags.first,
                draftMode = target != null,
            )
        }.recoverLoad(loadRetry) { AddState(today = today, load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(EditorConstants.STOP_TIMEOUT_MILLIS),
                AddState(today = today),
            )

    init {
        loadDraft()
    }

    override fun retry() {
        super.retry()
        if (draft.value == null) loadDraft()
    }

    private fun loadDraft() {
        viewModelScope.launch {
            try {
                val main = mainCurrency.first()
                val currencies = currencyRepository.currencies()
                allCurrencies.value = currencies
                draft.value = restoredDraft?.toDraft(currencies, main) ?: seededDraft(currencies, main)
            } catch (error: DomainError) {
                loadError.value = error
            }
        }
    }

    private fun seededDraft(currencies: List<Currency>, main: Currency) = Draft(
        expression = seed.expression,
        currency = seed.currencyCode?.let { code -> currencies.firstOrNull { it.code == code } } ?: main,
        date = seed.date ?: today,
        time = seed.time ?: LocalTime.now(clock).truncatedTo(ChronoUnit.MINUTES),
        tagIds = seed.tagIds,
        note = seed.note.take(EditorConstants.NOTE_MAX_LENGTH),
    )

    fun onKey(key: KeypadKey) {
        draft.update { it?.copy(expression = ExpressionInput.apply(it.expression, key)) }
    }

    fun selectToday() = setDate(today)

    fun selectYesterday() = setDate(today.minusDays(1))

    override fun toggleTag(tagId: Long) {
        tagsTouched = true
        super.toggleTag(tagId)
    }

    override fun setNote(note: String) {
        super.setNote(note)
        if (tagsTouched || note.isBlank()) return
        val match = recentExpenses.value.firstOrNull { it.notes.trim().equals(note.trim(), ignoreCase = true) }
        if (match != null) draft.update { it?.copy(tagIds = match.tags.map { tag -> tag.id }) }
    }

    override fun confirmTags() {
        tagsTouched = true
        super.confirmTags()
    }

    fun repeat(item: RepeatItem) {
        tagsTouched = true
        draft.update {
            it?.copy(
                expression = minorToInput(item.amountMinor, item.currency.exponent),
                currency = item.currency,
                tagIds = item.tags.map { tag -> tag.id },
                note = item.note,
                manualRate = null,
            )
        }
    }

    fun expand() {
        val value = draft.value ?: return
        viewModelScope.launch { eventChannel.send(EditorEvent.OpenForm(value.toSeed())) }
    }

    override fun save() {
        val value = draft.value ?: return
        if (saving.value) return
        saving.value = true
        viewModelScope.launch {
            try {
                val main = mainCurrency.first()
                val minor = currencyRepository.evaluateAmount(value.expression, value.currency.code)
                when (val decision = rateForSave(value, main, minor)) {
                    RateDecision.NeedsRate -> Unit
                    is RateDecision.Ready -> finish(value, minor, decision.rate)
                }
            } catch (error: DomainError) {
                eventChannel.send(EditorEvent.Error(error.code))
            } finally {
                saving.value = false
            }
        }
    }

    private suspend fun finish(value: Draft, minor: Long, rate: ExchangeRate?) {
        val draftTarget = target
        if (draftTarget != null) {
            eventChannel.send(
                EditorEvent.DraftReturned(
                    DraftResult(draftTarget, value.toSeed(), minor, rate, rateTyped = rateTyped(value)),
                ),
            )
        } else {
            eventChannel.send(EditorEvent.Saved(expenses.create(expenseDraftOf(value, rate))))
        }
    }

    private fun dateChoiceOf(date: LocalDate): DateChoice = when (date) {
        today -> DateChoice.Today
        today.minusDays(1) -> DateChoice.Yesterday
        else -> DateChoice.Other
    }

    private fun chipTags(selected: List<Long>, data: TagData, suggested: List<TagSuggestion>): List<Tag> {
        val byId = data.all.associateBy { it.id }
        val usedIds = data.mostUsed.map { it.id }.toSet()
        val fallback = data.groups.flatMap { it.tags }.filterNot { it.id in usedIds }
        val base = (data.mostUsed + fallback).take(data.count)
        val extra = selected.filter { id -> base.none { it.id == id } }.mapNotNull { byId[it] }
        val first = suggested.mapNotNull { byId[it.tagId] }
        val firstIds = first.map { it.id }.toSet()
        return first + (extra + base).filterNot { it.id in firstIds }
    }

    private data class TagData(val count: Int, val mostUsed: List<Tag>, val all: List<Tag>, val groups: List<TagGroup>)

    private data class Preview(
        val draft: Draft?,
        val amount: AmountPreview,
        val rate: RateState,
        val main: Currency,
        val conversion: Conversion?,
    )

    private data class Lists(
        val currencies: List<Currency>,
        val recent: List<Expense>,
        val tags: TagData,
        val prefs: Preferences,
        val suggestions: List<TagSuggestion>,
    )
}

internal fun orderedCurrencies(
    main: Currency,
    all: List<Currency>,
    recent: List<Expense>,
    pinned: List<String> = emptyList(),
): List<Currency> {
    val recentCodes = recent.map { it.currency.code }.distinct()
    val byCode = all.associateBy { it.code }
    val front = (listOf(main.code) + pinned + recentCodes).distinct().mapNotNull {
        byCode[it]
            ?: main.takeIf { _ -> it == main.code }
    }
    return front + all.filterNot { currency -> front.any { it.code == currency.code } }
}

internal fun repeatItems(recent: List<Expense>, mode: RepeatLabel): List<RepeatItem> = recent
    .distinctBy { listOf(it.notes.trim().lowercase(), it.amountMinor, it.currency.code, it.tags.map { tag -> tag.id }) }
    .take(EditorConstants.REPEAT_CHOICES)
    .map {
        val amountText = formatMoney(it.amountMinor, it.currency.format(), FractionMode.Auto)
        RepeatItem(
            note = it.notes,
            amountMinor = it.amountMinor,
            currency = it.currency,
            amountText = amountText,
            tags = it.tags,
            label = repeatChipLabel(it.notes, it.tags, amountText, mode),
        )
    }
