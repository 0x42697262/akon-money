package com.wineff.akonmoney.ui.feature.editor.edit

import androidx.compose.runtime.Immutable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Currency
import com.wineff.akonmoney.domain.model.ExchangeRate
import com.wineff.akonmoney.domain.model.Expense
import com.wineff.akonmoney.domain.model.RateOrigin
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.ExpenseRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.TagGroup
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.minorToFixedInput
import com.wineff.akonmoney.ui.core.navigation.DraftResult
import com.wineff.akonmoney.ui.core.navigation.DraftTarget
import com.wineff.akonmoney.ui.core.navigation.ExpenseSeed
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import com.wineff.akonmoney.ui.feature.editor.AmountPreview
import com.wineff.akonmoney.ui.feature.editor.Conversion
import com.wineff.akonmoney.ui.feature.editor.Draft
import com.wineff.akonmoney.ui.feature.editor.DraftViewModel
import com.wineff.akonmoney.ui.feature.editor.EditorConstants
import com.wineff.akonmoney.ui.feature.editor.EditorDialog
import com.wineff.akonmoney.ui.feature.editor.EditorEvent
import com.wineff.akonmoney.ui.feature.editor.RateState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.temporal.ChronoUnit

private val ALLOWED_EXPRESSION_CHARS: Set<Char> = "0123456789.+-*/()×÷−x ".toSet()

@Immutable
data class EditInfo(val id: Long, val createdAt: OffsetDateTime?, val updatedAt: OffsetDateTime?)

@Immutable
data class EditState(
    val today: LocalDate,
    val load: LoadState = LoadState.Loading,
    val isNew: Boolean = false,
    val draft: Draft? = null,
    val main: Currency? = null,
    val amount: AmountPreview = AmountPreview.Empty,
    val rate: RateState = RateState.Same,
    val conversion: Conversion? = null,
    val selectedTags: List<Tag> = emptyList(),
    val suggestedTags: List<Tag> = emptyList(),
    val tagGroups: List<TagGroup> = emptyList(),
    val currencies: List<Currency> = emptyList(),
    val info: EditInfo? = null,
    val showTransactionIds: Boolean = false,
    val dirty: Boolean = false,
    val canSave: Boolean = false,
    val saving: Boolean = false,
    val dialog: EditorDialog? = null,
    val target: DraftTarget? = null,
) {
    val hasMenu: Boolean get() = if (target != null) !target.isNewRow else !isNew
}

class EditViewModel(
    savedState: SavedStateHandle,
    private val expenseId: Long?,
    seed: ExpenseSeed?,
    private val expenses: ExpenseRepository,
    tags: TagRepository,
    currencyRepository: CurrencyRepository,
    preferences: PreferencesRepository,
    clock: Clock,
    private val target: DraftTarget? = null,
) : DraftViewModel(savedState, currencyRepository, clock) {
    private val original = MutableStateFlow<Draft?>(null)
    private val info = MutableStateFlow<EditInfo?>(null)
    private val allCurrencies = MutableStateFlow<List<Currency>>(emptyList())
    private val tagData = combine(tags.tags(), preferences.preferences(), ::Pair)
    private val preview =
        combine(draft, amount, rate, mainCurrency, combine(original, conversion, ::Pair)) {
                draft,
                amount,
                rate,
                main,
                extra,
            ->
            Preview(draft, amount, rate, main, extra.first, extra.second)
        }
    private val suggestions =
        noteSuggestions(tags, expenseId).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val extras =
        combine(combine(tagData, suggestions, ::Pair), allCurrencies, info, dialog, saving) {
                tagInfo,
                currencies,
                shown,
                open,
                busy,
            ->
            Extras(tagInfo.first, currencies, shown, open, busy, tagInfo.second)
        }

    val state: StateFlow<EditState> =
        combine(preview, extras) { preview, extras ->
            val current = preview.draft ?: return@combine EditState(today = today, isNew = expenseId == null)
            val (allTags, prefs) = extras.tags
            val byId = allTags.associateBy { it.id }
            val dirty = isDirty(current, preview.original)
            EditState(
                today = today,
                load = LoadState.Content,
                isNew = expenseId == null,
                draft = current,
                main = preview.main,
                amount = preview.amount,
                rate = preview.rate,
                conversion = preview.conversion,
                selectedTags = current.tagIds.mapNotNull { byId[it] },
                suggestedTags =
                extras.suggestions.filterNot { it.tagId in current.tagIds }.mapNotNull { byId[it.tagId] },
                tagGroups = tagGroups(allTags, prefs.categories),
                currencies = extras.currencies,
                info = extras.info,
                showTransactionIds = prefs.showTransactionIds,
                dirty = dirty,
                canSave = preview.amount is AmountPreview.Value && preview.amount.minor > 0 && !extras.saving,
                saving = extras.saving,
                dialog = extras.dialog,
                target = target,
            )
        }.recoverLoad(loadRetry) { EditState(today = today, load = LoadState.Error, isNew = expenseId == null) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(EditorConstants.STOP_TIMEOUT_MILLIS),
                EditState(today = today, isNew = expenseId == null),
            )

    init {
        viewModelScope.launch {
            try {
                val main = mainCurrency.first()
                val currencies = currencyRepository.currencies()
                allCurrencies.value = currencies
                val loaded =
                    if (expenseId != null) {
                        val expense = expenses.get(expenseId)
                        info.value =
                            EditInfo(expense.id, parseOrNull(expense.createdAt), parseOrNull(expense.updatedAt))
                        draftOf(expense)
                    } else {
                        draftOf(seed ?: ExpenseSeed(), currencies, main)
                    }
                original.value = loaded
                draft.value = restoredDraft?.toDraft(currencies, loaded.currency) ?: loaded
            } catch (error: DomainError) {
                eventChannel.send(EditorEvent.Error(error.code))
                eventChannel.send(EditorEvent.Close)
            }
        }
    }

    fun setExpression(text: String) {
        val cleaned = text.filter { it in ALLOWED_EXPRESSION_CHARS }.take(EditorConstants.EXPRESSION_MAX_LENGTH)
        draft.update { it?.copy(expression = cleaned) }
    }

    fun removeTag(tagId: Long) {
        draft.update { it?.copy(tagIds = it.tagIds - tagId) }
    }

    fun back() {
        val current = draft.value
        if (current != null && isDirty(current, original.value)) {
            dialog.value = EditorDialog.Discard
        } else {
            viewModelScope.launch { eventChannel.send(EditorEvent.Close) }
        }
    }

    fun discard() {
        dialog.value = null
        viewModelScope.launch { eventChannel.send(EditorEvent.Close) }
    }

    fun duplicate() {
        val current = draft.value ?: return
        viewModelScope.launch {
            eventChannel.send(EditorEvent.Duplicate(current.toSeed().copy(date = null, time = null)))
        }
    }

    fun delete() {
        val draftTarget = target
        if (draftTarget != null) {
            deleteDraft(draftTarget)
        } else {
            deleteSaved()
        }
    }

    private fun deleteDraft(draftTarget: DraftTarget) {
        val value = draft.value ?: return
        viewModelScope.launch {
            eventChannel.send(EditorEvent.DraftReturned(DraftResult(draftTarget, value.toSeed(), 0, deleted = true)))
        }
    }

    private fun deleteSaved() {
        val id = expenseId ?: return
        viewModelScope.launch {
            try {
                eventChannel.send(EditorEvent.Deleted(expenses.delete(id)))
            } catch (error: DomainError) {
                eventChannel.send(EditorEvent.Error(error.code))
            }
        }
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
            original.value = value
            eventChannel.send(
                EditorEvent.DraftReturned(
                    DraftResult(draftTarget, value.toSeed(), minor, rate, rateTyped = rateTyped(value)),
                ),
            )
            return
        }
        val input = expenseDraftOf(value, rate)
        val saved = if (expenseId != null) expenses.update(expenseId, input) else expenses.create(input)
        original.value = value
        eventChannel.send(EditorEvent.Saved(saved))
    }

    private fun isDirty(current: Draft, original: Draft?): Boolean {
        if (expenseId != null || target?.isNewRow == false) return original != null && current != original
        return current.expression.isNotBlank() || current.note.isNotBlank() || current.tagIds.isNotEmpty()
    }

    private fun draftOf(expense: Expense): Draft {
        val rateDate = expense.rateDate
        val keptRate =
            if (expense.isForeign && expense.rateSource != RateOrigin.Same && rateDate != null) {
                ExchangeRate(expense.exchangeRate, expense.rateSource, rateDate)
            } else {
                null
            }
        return Draft(
            expression = minorToFixedInput(expense.amountMinor, expense.currency.exponent),
            currency = expense.currency,
            date = expense.spentOn,
            time =
            parseOrNull(expense.spentAt)
                ?.atZoneSameInstant(clock.zone)
                ?.toLocalTime()
                ?.truncatedTo(ChronoUnit.MINUTES)
                ?: LocalTime.MIDNIGHT,
            tagIds = expense.tags.map { it.id },
            note = expense.notes,
            manualRate = keptRate,
        )
    }

    private fun draftOf(seed: ExpenseSeed, currencies: List<Currency>, main: Currency): Draft = Draft(
        expression = seed.expression,
        currency = seed.currencyCode?.let { code -> currencies.firstOrNull { it.code == code } } ?: main,
        date = seed.date ?: today,
        time = seed.time ?: LocalTime.now(clock).truncatedTo(ChronoUnit.MINUTES),
        tagIds = seed.tagIds,
        note = seed.note.take(EditorConstants.NOTE_MAX_LENGTH),
    )

    private fun parseOrNull(text: String): OffsetDateTime? = runCatching {
        OffsetDateTime.parse(text.trim()).atZoneSameInstant(clock.zone).toOffsetDateTime()
    }.getOrNull()

    private data class Preview(
        val draft: Draft?,
        val amount: AmountPreview,
        val rate: RateState,
        val main: Currency,
        val original: Draft?,
        val conversion: Conversion?,
    )

    private data class Extras(
        val tags: Pair<List<Tag>, com.wineff.akonmoney.domain.preferences.Preferences>,
        val currencies: List<Currency>,
        val info: EditInfo?,
        val dialog: EditorDialog?,
        val saving: Boolean,
        val suggestions: List<TagSuggestion>,
    )
}
