package com.wineff.akonmoney.ui.feature.backup.csv

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.CsvBuiltInPreset
import com.wineff.akonmoney.domain.model.CsvColumnKey
import com.wineff.akonmoney.domain.model.CsvExportRequest
import com.wineff.akonmoney.domain.model.CsvLayout
import com.wineff.akonmoney.domain.model.CsvPreset
import com.wineff.akonmoney.domain.model.CsvPresets
import com.wineff.akonmoney.domain.model.CsvSeparator
import com.wineff.akonmoney.domain.model.FileLocation
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.repository.CsvExportRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.components.tagpicker.tagGroups
import com.wineff.akonmoney.ui.core.state.catchDomainError
import com.wineff.akonmoney.ui.feature.backup.BackupConstants
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Clock
import java.time.LocalDate

class CsvExportViewModel(
    private val savedState: SavedStateHandle,
    private val export: CsvExportRepository,
    tags: TagRepository,
    categories: Flow<List<String>>,
    clock: Clock,
) : ViewModel() {
    private val today: LocalDate = LocalDate.now(clock)
    private val draft: StateFlow<CsvDraft> = savedState.getStateFlow(CsvExportConstants.DRAFT_STATE_KEY, CsvDraft())
    private val sheet = MutableStateFlow<CsvExportSheet?>(null)
    private val busy = MutableStateFlow(false)
    private val eventChannel = Channel<CsvExportEvent>(Channel.BUFFERED)
    private val presets: StateFlow<List<CsvPreset>> =
        export.presets().catchDomainError { emptyList() }
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    private val knownCurrencies = MutableStateFlow<List<String>>(emptyList())

    val events: Flow<CsvExportEvent> = eventChannel.receiveAsFlow()

    private val summary: Flow<CsvSummaryState> =
        draft
            .map { it.request() }
            .distinctUntilChanged()
            .transformLatest { request ->
                if (request.columns.isEmpty()) {
                    emit(CsvSummaryState.NoColumns)
                } else {
                    emit(CsvSummaryState.Loading)
                    emit(summaryOf(request))
                }
            }

    private val tagData =
        combine(tags.tags(), categories, ::Pair).catchDomainError {
            emptyList<Tag>() to emptyList()
        }

    private val defaultHeaders: Flow<Map<CsvColumnKey, String>> =
        flow { emit(export.defaultHeaders()) }.catchDomainError { emptyMap() }
    private val ui = combine(sheet, busy, presets, defaultHeaders, ::Ui)

    val state: StateFlow<CsvExportState> =
        combine(draft, summary, tagData, ui, knownCurrencies) { current, summary, (allTags, categories), ui, known ->
            val byId = allTags.associateBy { it.id }
            val ready = (summary as? CsvSummaryState.Ready)?.summary
            CsvExportState(
                today = today,
                preset = current.preset,
                savedPresets = ui.presets.map { it.name },
                layout = current.layout,
                range = current.range,
                from = current.from,
                to = current.to,
                includeTags = current.includeTagIds.mapNotNull(byId::get),
                excludeTags = current.excludeTagIds.mapNotNull(byId::get),
                groups = tagGroups(allTags, categories),
                currencies = ready?.currencies ?: known,
                currencyCode = current.currencyCode,
                summary = summary,
                sheet = ui.sheet,
                busy = ui.busy,
                defaultHeaders = ui.headers,
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(BackupConstants.STOP_TIMEOUT_MILLIS),
            CsvExportState(today = today),
        )

    fun fileName(): String = BackupConstants.CSV_FILE_PREFIX + today + BackupConstants.CSV_FILE_SUFFIX

    fun choosePreset(preset: CsvBuiltInPreset) =
        edit { it.withLayout(CsvPresets.layout(preset), CsvPresetChoice.BuiltIn(preset)) }

    fun chooseSaved(name: String) {
        val saved = presets.value.firstOrNull { it.name == name } ?: return
        edit { it.withLayout(saved.layout, CsvPresetChoice.Saved(name)) }
    }

    fun chooseCustom() = edit { it.copy(preset = CsvPresetChoice.Custom) }

    fun setRange(range: CsvRange) = edit { it.copy(range = range, from = null, to = null) }

    fun setCustomRange(from: LocalDate, to: LocalDate) {
        sheet.value = null
        edit { it.copy(range = CsvRange.Custom, from = minOf(from, to), to = maxOf(from, to)) }
    }

    fun setCurrency(code: String?) = edit { it.copy(currencyCode = code) }

    fun cycleTag(tagId: Long) = edit { current ->
        when (tagId) {
            in current.includeTagIds ->
                current.copy(
                    includeTagIds = ArrayList(current.includeTagIds - tagId),
                    excludeTagIds = ArrayList(current.excludeTagIds + tagId),
                )

            in current.excludeTagIds -> current.copy(excludeTagIds = ArrayList(current.excludeTagIds - tagId))

            else -> current.copy(includeTagIds = ArrayList(current.includeTagIds + tagId))
        }
    }

    fun removeTag(tagId: Long) = edit {
        it.copy(
            includeTagIds = ArrayList(it.includeTagIds - tagId),
            excludeTagIds = ArrayList(it.excludeTagIds - tagId),
        )
    }

    fun toggleColumn(key: CsvColumnKey) = editLayout { it.toggle(key) }

    fun renameColumn(key: CsvColumnKey, header: String) {
        sheet.value = CsvExportSheet.Columns
        editLayout { it.rename(key, header) }
    }

    fun moveColumn(key: CsvColumnKey, target: CsvColumnKey) = editLayout { layout ->
        val from = layout.columns.indexOfFirst { it.key == key }
        val to = layout.columns.indexOfFirst { it.key == target }
        if (from < 0 || to < 0) layout else layout.move(key, to - from)
    }

    fun setAmountsDivided(value: Boolean) = editLayout { it.copy(format = it.format.copy(amountsDivided = value)) }

    fun setDateOnly(value: Boolean) = editLayout { it.copy(format = it.format.copy(dateOnly = value)) }

    fun setTagsAsIds(value: Boolean) = editLayout { it.copy(format = it.format.copy(tagsAsIds = value)) }

    fun setSeparator(value: CsvSeparator) = editLayout { it.copy(format = it.format.copy(separator = value)) }

    fun openSheet(next: CsvExportSheet) {
        sheet.value = next
    }

    fun closeSheet() {
        sheet.value = null
    }

    fun tagsQuery(query: String) = editTagsSheet { it.copy(query = query) }

    fun tagsCategory(category: String?) = editTagsSheet { it.copy(category = category) }

    fun savePreset(name: String) {
        val trimmed = name.trim().take(CsvExportConstants.MAX_PRESET_NAME)
        if (trimmed.isEmpty()) return
        sheet.value = null
        perform {
            val saved = CsvPreset(trimmed, draft.value.layout)
            export.savePresets(presets.value.filterNot { it.name == trimmed } + saved)
            edit { it.copy(preset = CsvPresetChoice.Saved(trimmed)) }
            eventChannel.send(CsvExportEvent.PresetSaved(trimmed))
        }
    }

    fun deletePreset(name: String) = perform {
        export.savePresets(presets.value.filterNot { it.name == name })
        if (draft.value.preset == CsvPresetChoice.Saved(name)) edit { it.copy(preset = CsvPresetChoice.Custom) }
    }

    fun save(uri: String) = perform {
        val written = export.export(draft.value.request(), FileLocation.Document(uri))
        eventChannel.send(CsvExportEvent.Saved(written.toLong()))
    }

    fun share() = perform {
        val uri = export.share(draft.value.request(), fileName())
        eventChannel.send(CsvExportEvent.Share(uri))
    }

    private suspend fun summaryOf(request: CsvExportRequest): CsvSummaryState = try {
        val result = export.summary(request)
        knownCurrencies.value = result.currencies
        CsvSummaryState.Ready(result)
    } catch (error: DomainError) {
        eventChannel.send(CsvExportEvent.Failed(error.code))
        CsvSummaryState.Unavailable
    }

    private fun CsvDraft.request(): CsvExportRequest =
        CsvExportRequest(layout.exportColumns(), filter(today), separator)

    private fun edit(change: (CsvDraft) -> CsvDraft) {
        savedState[CsvExportConstants.DRAFT_STATE_KEY] = change(draft.value)
    }

    private fun editLayout(change: (CsvLayout) -> CsvLayout) =
        edit { it.withLayout(change(it.layout), CsvPresetChoice.Custom) }

    private fun editTagsSheet(change: (CsvExportSheet.Tags) -> CsvExportSheet.Tags) {
        sheet.update { open -> if (open is CsvExportSheet.Tags) change(open) else open }
    }

    private fun perform(block: suspend () -> Unit) {
        if (busy.value) return
        busy.value = true
        viewModelScope.launch {
            try {
                block()
            } catch (error: DomainError) {
                eventChannel.send(CsvExportEvent.Failed(error.code))
            } finally {
                busy.value = false
            }
        }
    }

    private data class Ui(
        val sheet: CsvExportSheet?,
        val busy: Boolean,
        val presets: List<CsvPreset>,
        val headers: Map<CsvColumnKey, String>,
    )
}

object CsvExportConstants {
    const val DRAFT_STATE_KEY = "csv_export_draft"
    const val MAX_PRESET_NAME = 40
}
