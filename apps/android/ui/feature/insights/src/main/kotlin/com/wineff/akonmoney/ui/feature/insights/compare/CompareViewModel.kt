package com.wineff.akonmoney.ui.feature.insights.compare

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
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
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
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
    private val trendPoint = savedState.getStateFlow<Int?>(CompareConstants.TREND_POINT_KEY, null)
    private val loadRetry = LoadRetry()
    private val eventChannel = Channel<CompareEvent>(Channel.BUFFERED)

    val events: Flow<CompareEvent> = eventChannel.receiveAsFlow()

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

    private val dialogs = combine(picker, customRange, ::Pair)

    val state: StateFlow<CompareState> =
        combine(loaded, allTags, categories, dialogs, trendPoint) { loaded, tags, categories, dialogs, point ->
            val (picker, custom) = dialogs
            val ready = loaded.picked.size >= CompareConstants.MIN_TAGS
            CompareState(
                load = LoadState.Content,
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
                trendPoint = point,
            )
        }.recoverLoad(loadRetry) { CompareState(load = LoadState.Error) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(CompareConstants.STOP_TIMEOUT_MILLIS),
                CompareState(),
            )

    fun retry() = loadRetry.retry()

    fun selectTrendPoint(index: Int?) {
        savedState[CompareConstants.TREND_POINT_KEY] = index
    }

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
        viewModelScope.launch { saving { compare.setTagIds(picked) } }
    }

    fun removeTag(tagId: Long) {
        viewModelScope.launch { saving { compare.setTagIds(selection.first().tagIds - tagId) } }
    }

    fun setRange(range: InsightsRange) {
        if (range == InsightsRange.Custom) {
            savedState[CompareConstants.DIALOG_KEY] = true
            return
        }
        viewModelScope.launch { saving { compare.setPeriod(InsightsPeriod(range)) } }
    }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        savedState[CompareConstants.DIALOG_KEY] = false
        viewModelScope.launch {
            saving { compare.setPeriod(InsightsPeriod(InsightsRange.Custom, minOf(from, to), maxOf(from, to))) }
        }
    }

    fun dismissDialog() {
        setPicker(null)
        savedState[CompareConstants.DIALOG_KEY] = false
    }

    private suspend fun saving(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: DomainError) {
            eventChannel.send(CompareEvent.SaveFailed(error.code))
        }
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
