package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.model.DateRange
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.InsightsPeriod
import com.wineff.akonmoney.domain.preferences.InsightsRange
import com.wineff.akonmoney.domain.report.CompareSelection
import com.wineff.akonmoney.domain.report.TagComparison
import com.wineff.akonmoney.domain.repository.CompareRepository
import com.wineff.akonmoney.domain.repository.CurrencyRepository
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.SavedTagPicker
import com.wineff.akonmoney.ui.core.components.tagpicker.TagPickerState
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.format.CurrencyFormat
import com.wineff.akonmoney.ui.core.format.format
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

class CompareViewModel(
    private val savedState: SavedStateHandle,
    private val compare: CompareRepository,
    tags: TagRepository,
    preferences: PreferencesRepository,
    currency: CurrencyRepository,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val selection = compare.selection().distinctUntilChanged()
    private val allTags = tags.tags().distinctUntilChanged()
    private val categories = preferences.preferences().map { it.categories }.distinctUntilChanged()
    private val picker = savedState.getStateFlow<SavedTagPicker?>(CompareConstants.PICKER_KEY, null)
    private val customRange = savedState.getStateFlow(CompareConstants.DIALOG_KEY, false)

    private val loaded =
        combine(selection, allTags) { chosen, tags -> chosen to selectedTags(chosen, tags) }
            .distinctUntilChanged()
            .flatMapLatest { (chosen, picked) ->
                val range = compareRange(chosen.period, today)
                val result =
                    if (picked.size < CompareConstants.MIN_TAGS) {
                        flowOf(TagComparison.EMPTY)
                    } else {
                        compare.compare(picked.map { it.id }, range)
                    }
                combine(result, currency.mainCurrency().distinctUntilChanged()) { comparison, main ->
                    Loaded(chosen, picked, range, comparison, main.format())
                }
            }

    val state: StateFlow<CompareState> =
        combine(loaded, allTags, categories, picker, customRange) { loaded, tags, categories, picker, custom ->
            val ready = loaded.picked.size >= CompareConstants.MIN_TAGS
            CompareState(
                loading = false,
                period = loaded.selection.period,
                from = loaded.range.from,
                to = loaded.range.to,
                selected = loaded.picked,
                rows = if (ready) compareRows(loaded.comparison, loaded.picked, loaded.format) else emptyList(),
                trend = if (ready) compareTrend(loaded.comparison, loaded.picked, loaded.format) else null,
                groups = tagGroups(tags, categories),
                picker = picker?.toState(),
                dialog =
                when {
                    picker != null -> CompareDialog.Picker
                    custom -> CompareDialog.CustomRange
                    else -> null
                },
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(CompareConstants.STOP_TIMEOUT_MILLIS),
            CompareState(),
        )

    fun openPicker() {
        setPicker(TagPickerState(state.value.selected.map { it.id }))
    }

    fun pickerToggle(tagId: Long) = editPicker { it.toggle(tagId) }

    fun pickerRemove(tagId: Long) = editPicker { it.remove(tagId) }

    fun pickerQuery(query: String) = editPicker { it.withQuery(query) }

    fun pickerCategory(category: String?) = editPicker { it.withCategory(category) }

    fun confirmPicker() {
        val picked = picker.value?.toState()?.selected ?: return
        setPicker(null)
        viewModelScope.launch { compare.setTagIds(picked) }
    }

    fun removeTag(tagId: Long) {
        viewModelScope.launch { compare.setTagIds(selection.first().tagIds - tagId) }
    }

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            savedState[CompareConstants.DIALOG_KEY] = true
            return
        }
        viewModelScope.launch { compare.setPeriod(InsightsPeriod(range)) }
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        savedState[CompareConstants.DIALOG_KEY] = false
        viewModelScope.launch {
            compare.setPeriod(InsightsPeriod(InsightsRange.Custom, minOf(from, to), maxOf(from, to)))
        }
    }

    fun dismissDialog() {
        setPicker(null)
        savedState[CompareConstants.DIALOG_KEY] = false
    }

    private fun editPicker(change: (TagPickerState) -> TagPickerState) {
        val current = picker.value?.toState() ?: return
        setPicker(change(current))
    }

    private fun setPicker(next: TagPickerState?) {
        savedState[CompareConstants.PICKER_KEY] = next?.let(SavedTagPicker::of)
    }

    private data class Loaded(
        val selection: CompareSelection,
        val picked: List<Tag>,
        val range: DateRange,
        val comparison: TagComparison,
        val format: CurrencyFormat,
    )
}
