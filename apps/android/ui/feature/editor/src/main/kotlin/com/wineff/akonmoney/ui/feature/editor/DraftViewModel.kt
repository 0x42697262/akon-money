package com.wineff.akonmoney.ui.feature.editor

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.DraftAmount
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.ExpenseDraft
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.RateResolution
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.model.payeeSet
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.SavedTagPicker
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.format.FractionMode
import com.wineff.akonmoney.ui.core.format.format
import com.wineff.akonmoney.ui.core.format.formatMoney
import com.wineff.akonmoney.ui.core.state.LoadRetry
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

abstract class DraftViewModel(
    protected val savedState: SavedStateHandle,
    protected val currencyRepository: CurrencyRepository,
    protected val clock: Clock,
) : ViewModel() {
    protected val restoredDraft: SavedDraft? = savedState[EditorConstants.DRAFT_STATE_KEY]
    protected val draft = MutableStateFlow<Draft?>(null)
    protected val dialog =
        MutableStateFlow(savedState.get<SavedDialog>(EditorConstants.DIALOG_STATE_KEY)?.dialog)
    protected val saving = MutableStateFlow(false)
    protected val loadRetry = LoadRetry()
    protected val loadError = MutableStateFlow<DomainError?>(null)
    private val picker =
        MutableStateFlow(savedState.get<SavedTagPicker>(EditorConstants.PICKER_STATE_KEY)?.toState())
    val tagPicker: StateFlow<TagPickerState?> = picker.asStateFlow()
    protected val eventChannel = Channel<EditorEvent>(Channel.BUFFERED)
    protected val mainCurrency: Flow<Currency> = currencyRepository.mainCurrency()
    private var saveAfterRate = false
    private var shownSuggestions: List<TagSuggestion> = emptyList()

    val events: Flow<EditorEvent> = eventChannel.receiveAsFlow()

    protected val today: LocalDate get() = LocalDate.now(clock)

    protected val amount: Flow<AmountPreview> =
        draft
            .filterNotNull()
            .map { it.expression to it.currency }
            .distinctUntilChanged()
            .mapLatest { (expression, currency) -> evaluate(expression, currency) }
            .onStart { emit(AmountPreview.Empty) }

    protected val rate: Flow<RateState> =
        combine(draft.filterNotNull(), mainCurrency) { current, main -> RateKey(current, main) }
            .distinctUntilChanged()
            .transformLatest { key ->
                val manual = key.manualRate
                when {
                    key.currency.code == key.main.code -> emit(RateState.Same)

                    manual != null -> emit(RateState.Resolved(manual))

                    else -> {
                        emit(RateState.Loading)
                        emit(resolveQuietly(key.currency.code, key.date))
                    }
                }
            }.onStart { emit(RateState.Same) }

    protected val conversion: Flow<Conversion?> =
        combine(amount, rate, draft.filterNotNull().map { it.currency }, mainCurrency, ::ConversionKey)
            .distinctUntilChanged()
            .mapLatest(::conversionFor)

    protected fun noteSuggestions(tags: TagRepository, editing: Long? = null): Flow<List<TagSuggestion>> = draft
        .filterNotNull()
        .map { it.note.trim() }
        .distinctUntilChanged()
        .debounce { note -> if (note.isEmpty()) 0L else EditorConstants.SUGGEST_DEBOUNCE_MILLIS }
        .mapLatest { note ->
            if (note.isEmpty()) emptyList() else suggestQuietly(tags, TagQuery(note, excludeExpenseId = editing))
        }
        .map { next -> keepPlaces(shownSuggestions, next).also { shownSuggestions = it } }
        .distinctUntilChanged()

    private suspend fun suggestQuietly(tags: TagRepository, query: TagQuery): List<TagSuggestion> = try {
        tags.suggest(query, EditorConstants.SUGGESTION_LIMIT)
    } catch (_: DomainError) {
        emptyList()
    }

    init {
        viewModelScope.launch {
            draft.filterNotNull().collect { savedState[EditorConstants.DRAFT_STATE_KEY] = SavedDraft.of(it) }
        }
        viewModelScope.launch {
            dialog.collect { savedState[EditorConstants.DIALOG_STATE_KEY] = SavedDialog.of(it) }
        }
        viewModelScope.launch {
            picker.collect { savedState[EditorConstants.PICKER_STATE_KEY] = it?.let(SavedTagPicker::of) }
        }
    }

    open fun retry() {
        loadError.value = null
        loadRetry.retry()
    }

    fun setCurrency(currency: Currency) {
        draft.update { it?.copy(currency = currency, manualRate = null) }
        dialog.value = null
    }

    fun setDate(date: LocalDate) {
        draft.update { it?.copy(date = date, manualRate = if (it.date == date) it.manualRate else null) }
        dialog.value = null
    }

    fun setTime(time: LocalTime) {
        draft.update { it?.copy(time = time) }
        dialog.value = null
    }

    open fun toggleTag(tagId: Long) {
        draft.update { current ->
            current?.copy(tagIds = if (tagId in current.tagIds) current.tagIds - tagId else current.tagIds + tagId)
        }
    }

    fun openTagPicker() {
        picker.value = TagPickerState(draft.value?.tagIds.orEmpty())
        dialog.value = EditorDialog.TagPicker
    }

    fun pickerToggle(tagId: Long) = editPicker { it.toggle(tagId) }

    fun pickerRemove(tagId: Long) = editPicker { it.remove(tagId) }

    fun pickerQuery(query: String) = editPicker { it.withQuery(query) }

    fun pickerCategory(category: String?) = editPicker { it.withCategory(category) }

    private fun editPicker(change: (TagPickerState) -> TagPickerState) =
        picker.update { change(it ?: TagPickerState(draft.value?.tagIds.orEmpty())) }

    open fun confirmTags() {
        val picked = picker.value ?: TagPickerState(draft.value?.tagIds.orEmpty())
        draft.update { it?.copy(tagIds = picked.selected) }
        picker.value = null
        dialog.value = null
    }

    open fun setNote(note: String) {
        draft.update { it?.copy(note = note.take(EditorConstants.NOTE_MAX_LENGTH)) }
    }

    fun openDialog(next: EditorDialog) {
        dialog.value = next
    }

    open fun dismissDialog() {
        saveAfterRate = false
        picker.value = null
        dialog.value = null
    }

    fun editRate(main: Currency, lastKnown: ExchangeRate?, current: ExchangeRate?, amountMinor: Long?) {
        val value = draft.value ?: return
        dialog.value =
            EditorDialog.ManualRate(
                currency = value.currency,
                main = main,
                date = value.date,
                initial = (current ?: lastKnown)?.rate.orEmpty(),
                lastKnown = lastKnown,
                amountMinor = amountMinor,
                reason = if (current != null) RatePromptReason.Override else promptReasonFor(value.currency),
            )
    }

    private val manualRateText = MutableStateFlow<Pair<EditorDialog, String>?>(null)
    private var typedRate: ExchangeRate? = null

    val ratePreview: StateFlow<String?> =
        combine(dialog, manualRateText, ::Pair)
            .mapLatest { (current, typed) -> manualRatePreview(current, typed) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(EditorConstants.STOP_TIMEOUT_MILLIS), null)

    fun previewManualRate(text: String) {
        val current = dialog.value as? EditorDialog.ManualRate ?: return
        manualRateText.value = current to text
    }

    private suspend fun manualRatePreview(current: EditorDialog?, typed: Pair<EditorDialog, String>?): String? {
        val manual = current as? EditorDialog.ManualRate
        val amount = manual?.amountMinor ?: return null
        val text = typed?.takeIf { it.first == manual }?.second ?: manual.initial
        return try {
            val minor = currencyRepository.convertAmount(
                amount,
                manual.currency.code,
                normalizedRate(text),
                manual.main.code,
            )
            formatMoney(minor, manual.main.format(), FractionMode.Always)
        } catch (_: DomainError) {
            null
        }
    }

    fun confirmManualRate(text: String) {
        val pending = dialog.value as? EditorDialog.ManualRate ?: return
        val value = normalizedRate(text)
        viewModelScope.launch {
            try {
                val rate = currencyRepository.setManualRate(pending.currency.code, pending.date, value)
                typedRate = rate
                draft.update { it?.copy(manualRate = rate) }
                dialog.value = null
                if (saveAfterRate) {
                    saveAfterRate = false
                    save()
                }
            } catch (error: DomainError) {
                eventChannel.send(EditorEvent.Error(error.code))
            }
        }
    }

    abstract fun save()

    protected fun rateTyped(value: Draft): Boolean = typedRate != null && value.manualRate == typedRate

    protected suspend fun rateForSave(value: Draft, main: Currency, amountMinor: Long?): RateDecision {
        val manual = value.manualRate
        return when {
            value.currency.code == main.code -> RateDecision.Ready(null)
            manual != null -> RateDecision.Ready(manual)
            else -> fetchRateForSave(value, main, amountMinor)
        }
    }

    private suspend fun fetchRateForSave(value: Draft, main: Currency, amountMinor: Long?): RateDecision =
        when (val resolution = currencyRepository.rateFor(value.currency.code, value.date)) {
            RateResolution.Same -> RateDecision.Ready(null)

            is RateResolution.Resolved -> RateDecision.Ready(resolution.rate)

            is RateResolution.NeedsManualRate -> {
                saveAfterRate = true
                dialog.value =
                    EditorDialog.ManualRate(
                        currency = value.currency,
                        main = main,
                        date = value.date,
                        initial = resolution.lastKnown?.rate.orEmpty(),
                        lastKnown = resolution.lastKnown,
                        amountMinor = amountMinor,
                        reason = promptReasonFor(value.currency),
                    )
                RateDecision.NeedsRate
            }
        }

    protected fun expenseDraftOf(value: Draft, rate: ExchangeRate?): ExpenseDraft = ExpenseDraft(
        amount = DraftAmount.Expression(value.expression),
        notes = value.note.trim(),
        spentAt = OffsetDateTime.of(value.date, value.time, clock.zone.rules.getOffset(value.date.atTime(value.time))),
        tagIds = value.tagIds,
        currencyCode = value.currency.code,
        rate = rate,
    )

    private suspend fun evaluate(expression: String, currency: Currency): AmountPreview {
        if (expression.isBlank()) return AmountPreview.Empty
        return try {
            val minor = currencyRepository.evaluateAmount(expression, currency.code)
            AmountPreview.Value(minor, formatMoney(minor, currency.format(), FractionMode.Always))
        } catch (error: DomainError) {
            AmountPreview.Invalid(error.code)
        }
    }

    private suspend fun conversionFor(key: ConversionKey): Conversion? = when (val rate = key.rate) {
        RateState.Same -> null
        RateState.Loading -> Conversion(null, null, missing = false)
        is RateState.Missing -> Conversion(null, null, missing = true)
        is RateState.Resolved -> resolvedConversion(key, rate.rate)
    }

    private suspend fun resolvedConversion(key: ConversionKey, rate: ExchangeRate): Conversion {
        val pending = rate.source == RateOrigin.EcbProvisional
        val value = key.amount as? AmountPreview.Value
            ?: return Conversion(null, rate.rate, missing = false, pending = pending)
        return try {
            val minor = currencyRepository.convertAmount(value.minor, key.from.code, rate.rate, key.main.code)
            Conversion(formatMoney(minor, key.main.format(), FractionMode.Always), rate.rate, false, pending)
        } catch (_: DomainError) {
            Conversion(null, rate.rate, missing = false, pending = pending, invalid = true)
        }
    }

    private suspend fun resolveQuietly(code: String, date: LocalDate): RateState = try {
        when (val resolution = currencyRepository.rateFor(code, date)) {
            RateResolution.Same -> RateState.Same
            is RateResolution.Resolved -> RateState.Resolved(resolution.rate)
            is RateResolution.NeedsManualRate -> RateState.Missing(resolution.lastKnown)
        }
    } catch (_: DomainError) {
        RateState.Missing(null)
    }

    protected sealed interface RateDecision {
        data class Ready(val rate: ExchangeRate?) : RateDecision

        data object NeedsRate : RateDecision
    }

    private data class ConversionKey(
        val amount: AmountPreview,
        val rate: RateState,
        val from: Currency,
        val main: Currency,
    )

    private data class RateKey(
        val currency: Currency,
        val date: LocalDate,
        val manualRate: ExchangeRate?,
        val main: Currency,
    ) {
        constructor(draft: Draft, main: Currency) : this(draft.currency, draft.date, draft.manualRate, main)
    }
}

internal fun normalizedRate(text: String): String = text.trim()

internal fun keepPlaces(shown: List<TagSuggestion>, next: List<TagSuggestion>): List<TagSuggestion> {
    val set = next.payeeSet()
    val setIds = set.map { it.tagId }.toSet()
    val rest = next.filterNot { it.tagId in setIds }
    val byId = rest.associateBy { it.tagId }
    val kept = shown.mapNotNull { byId[it.tagId] }
    val keptIds = kept.map { it.tagId }.toSet()
    return set + kept + rest.filterNot { it.tagId in keptIds }
}
