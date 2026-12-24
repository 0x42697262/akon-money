package com.wineff.akonmoney.ui.feature.tags

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.RecentColors
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagDraft
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.repository.PreferencesRepository
import com.wineff.akonmoney.domain.repository.TagRepository
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.state.LoadRetry
import com.wineff.akonmoney.ui.core.state.LoadState
import com.wineff.akonmoney.ui.core.state.recoverLoad
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

class TagsViewModel(
    private val savedState: SavedStateHandle,
    private val tags: TagRepository,
    private val preferences: PreferencesRepository,
) : ViewModel() {
    private val search = savedState.getStateFlow<String?>(TagsConstants.SEARCH_STATE_KEY, null)
    private val dialog =
        MutableStateFlow(savedState.get<SavedTagsDialog>(TagsConstants.DIALOG_STATE_KEY)?.toDialog())
    private val pendingOrder = MutableStateFlow<Order?>(null)
    private val eventChannel = Channel<TagsEvent>(Channel.BUFFERED)
    private var latest = Latest()
    private val loadRetry = LoadRetry()

    val events: Flow<TagsEvent> = eventChannel.receiveAsFlow()

    private val source = combine(tags.tags(), tags.usage(), preferences.preferences(), ::Source)

    val state: StateFlow<TagsState> =
        combine(source, pendingOrder, search, dialog) { source, pending, query, dialog ->
            buildState(source, pending, query, dialog)
        }.recoverLoad(loadRetry) { TagsState(load = LoadState.Error, search = search.value) }
            .stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(TagsConstants.STOP_TIMEOUT_MILLIS),
                TagsState(),
            )

    init {
        viewModelScope.launch {
            dialog.collect { savedState[TagsConstants.DIALOG_STATE_KEY] = SavedTagsDialog.of(it) }
        }
    }

    fun retry() = loadRetry.retry()

    fun setSearch(text: String?) {
        savedState[TagsConstants.SEARCH_STATE_KEY] = text
    }

    fun move(fromKey: String, toKey: String) {
        val moved = latest.sections.moving(fromKey, toKey) ?: return
        val order = Order(withVisibleOrder(latest.categories, moved.map { it.category }), moved.tagIds())
        latest = latest.copy(sections = moved)
        pendingOrder.value = order
    }

    fun commitOrder() {
        val order = pendingOrder.value ?: return
        val saved = latest
        viewModelScope.launch {
            failing {
                if (order.categories != saved.categories) preferences.setCategories(order.categories)
                if (order.tagIds != saved.preferences.tagOrder) preferences.setTagOrder(order.tagIds)
            }
        }
    }

    fun openNew() {
        dialog.value = TagsDialog.Editor(TagForm(showId = latest.preferences.modifiableTagIds))
    }

    fun openEdit(tagId: Long) {
        val row = latest.sections.flatMap { it.rows }.firstOrNull { it.tag.id == tagId } ?: return
        val tag = row.tag
        dialog.value =
            TagsDialog.Editor(
                TagForm(
                    editingId = tag.id,
                    name = tag.name,
                    category = tag.category,
                    color = tag.color,
                    isTransfer = tag.isTransfer,
                    idText = tag.id.toString(),
                    showId = latest.preferences.modifiableTagIds,
                    uses = row.uses,
                    icon = latest.preferences.tagIcons[tag.id],
                ),
            )
    }

    fun updateForm(form: TagForm) {
        if (dialog.value is TagsDialog.Editor) dialog.value = TagsDialog.Editor(form.copy(error = null))
    }

    fun saveTag() {
        val form = (dialog.value as? TagsDialog.Editor)?.form?.takeUnless { it.saving } ?: return
        val category = resolvedCategory(form)
        val (id, error) = validate(form)
        if (error != null) {
            dialog.value = TagsDialog.Editor(form.copy(error = error))
            return
        }
        dialog.value = TagsDialog.Editor(form.copy(saving = true))
        viewModelScope.launch {
            val draft = TagDraft(form.name.trim(), normalizedHex(form.color), category, form.isTransfer, id)
            val saved = storeTag(form, draft) ?: return@launch
            pendingOrder.value = null
            dialog.value = null
            try {
                saveTagSettings(form, saved.id, category)
            } catch (_: DomainError.StoredValueMalformed) {
                eventChannel.send(TagsEvent.IconsUnreadable(IconRetry(saved.id, form.icon)))
            } catch (error: DomainError) {
                eventChannel.send(TagsEvent.SavedWithoutSettings(error.code))
            }
        }
    }

    private suspend fun storeTag(form: TagForm, draft: TagDraft): Tag? {
        val editingId = form.editingId
        return try {
            if (editingId == null) tags.create(draft) else tags.update(editingId, draft)
        } catch (error: DomainError.Validation) {
            dialog.value = TagsDialog.Editor(form.copy(error = TagFormError.Store(error.code)))
            null
        } catch (error: DomainError) {
            dialog.value = TagsDialog.Editor(form)
            eventChannel.send(TagsEvent.Error(error.code))
            null
        }
    }

    private suspend fun saveTagSettings(form: TagForm, savedId: Long, category: String) {
        val editingId = form.editingId
        if (category !in latest.categories) preferences.setCategories(latest.categories + category)
        if (editingId != null && editingId != savedId) {
            moveReportTags(editingId, savedId)
            preferences.setTagIcon(editingId, null)
        }
        if (latest.preferences.tagIcons[savedId] != form.icon) preferences.setTagIcon(savedId, form.icon)
    }

    private suspend fun moveReportTags(from: Long, to: Long?) {
        val momentum = latest.preferences.momentum
        val impulse = latest.preferences.impulse
        val failures =
            listOfNotNull(
                attempt { if (momentum.leavesOut(from)) preferences.setMomentumSettings(momentum.movingTag(from, to)) },
                attempt { if (impulse.chooses(from)) preferences.setImpulseSettings(impulse.movingTag(from, to)) },
            )
        failures.firstOrNull()?.let { throw it }
    }

    private suspend fun attempt(write: suspend () -> Unit): DomainError? = try {
        write()
        null
    } catch (error: DomainError) {
        error
    }

    fun openIconPicker() {
        val form = (dialog.value as? TagsDialog.Editor)?.form ?: return
        dialog.value = TagsDialog.IconPicker(form)
    }

    fun searchIcons(query: String) {
        dialog.update { current ->
            (current as? TagsDialog.IconPicker)?.let { it.copy(picker = it.picker.copy(query = query)) } ?: current
        }
    }

    fun selectIconGroup(group: IconGroup?) {
        dialog.update { current ->
            (current as? TagsDialog.IconPicker)?.let { it.copy(picker = it.picker.copy(group = group)) } ?: current
        }
    }

    fun pickIcon(name: String) = closePicker { it.copy(icon = name) }

    fun resetIcon() = closePicker { it.copy(icon = null) }

    fun closeIconPicker() = closePicker { it }

    private fun closePicker(change: (TagForm) -> TagForm) {
        val form = (dialog.value as? TagsDialog.IconPicker)?.form ?: return
        dialog.value = TagsDialog.Editor(change(form))
    }

    fun openColorPicker() {
        val form = (dialog.value as? TagsDialog.Editor)?.form ?: return
        dialog.value = TagsDialog.ColorPicker(form, ColorPickerState.of(form.color))
    }

    fun selectColorSegment(segment: ColorSegment) = updatePicker { it.copy(segment = segment) }

    fun pickColor(color: Rgb) = updatePicker { it.picking(color) }

    fun pickSpectrum(target: Hsv) = updatePicker { it.dragging(target) }

    fun editHex(text: String) = updatePicker { it.typing(text) }

    fun applyColor() {
        val current = (dialog.value as? TagsDialog.ColorPicker)?.takeIf { it.picker.hexValid } ?: return
        val hex = current.picker.hex
        dialog.value = TagsDialog.Editor(current.form.copy(color = hex, customColor = null, error = null))
        val saved = latest.preferences.recentColors
        val preset = TagsConstants.PALETTE.any { it.equals(hex, ignoreCase = true) }
        val recent = if (preset) saved else RecentColors.adding(saved, hex)
        if (recent != saved) viewModelScope.launch { failing { preferences.setRecentColors(recent) } }
    }

    fun cancelColorPicker() {
        val form = (dialog.value as? TagsDialog.ColorPicker)?.form ?: return
        dialog.value = TagsDialog.Editor(form)
    }

    private fun updatePicker(change: (ColorPickerState) -> ColorPickerState) {
        dialog.update { current ->
            (current as? TagsDialog.ColorPicker)?.let { it.copy(picker = change(it.picker)) } ?: current
        }
    }

    fun askDeleteTag() {
        val form = (dialog.value as? TagsDialog.Editor)?.form ?: return
        if (form.editingId != null) dialog.value = TagsDialog.ConfirmDeleteTag(form)
    }

    fun cancelDeleteTag() {
        val form = (dialog.value as? TagsDialog.ConfirmDeleteTag)?.form ?: return
        dialog.value = TagsDialog.Editor(form)
    }

    fun confirmDeleteTag() {
        val form = (dialog.value as? TagsDialog.ConfirmDeleteTag)?.form ?: return
        val id = form.editingId ?: return
        dialog.value = null
        viewModelScope.launch {
            try {
                tags.delete(id)
            } catch (error: DomainError) {
                eventChannel.send(TagsEvent.Error(error.code))
                return@launch
            }
            eventChannel.send(TagsEvent.TagDeleted(form.name))
            try {
                moveReportTags(id, null)
            } catch (error: DomainError) {
                eventChannel.send(TagsEvent.SavedWithoutSettings(error.code))
            }
            try {
                preferences.setTagIcon(id, null)
            } catch (_: DomainError.StoredValueMalformed) {
                eventChannel.send(TagsEvent.IconsUnreadable(IconRetry(id, icon = null)))
            } catch (error: DomainError) {
                eventChannel.send(TagsEvent.SavedWithoutSettings(error.code))
            }
        }
    }

    private suspend fun retryIconOrReset(retry: IconRetry) {
        try {
            preferences.setTagIcon(retry.tagId, retry.icon)
        } catch (_: DomainError.StoredValueMalformed) {
            preferences.resetTagIcons()
            retry.icon?.let { preferences.setTagIcon(retry.tagId, it) }
            eventChannel.send(TagsEvent.IconsReset)
        }
    }

    fun openCategories() {
        dialog.value = TagsDialog.Categories
    }

    fun startAddCategory() {
        dialog.value = TagsDialog.CategoryName(original = null, text = "")
    }

    fun startRenameCategory(name: String) {
        dialog.value = TagsDialog.CategoryName(original = name, text = name)
    }

    fun updateCategoryName(text: String) {
        dialog.update { current -> (current as? TagsDialog.CategoryName)?.copy(text = text, error = null) ?: current }
    }

    fun saveCategoryName() {
        val current = dialog.value as? TagsDialog.CategoryName ?: return
        val name = current.text.trim()
        val full = latest.categories
        val error =
            when {
                name.isEmpty() -> CategoryNameError.Required
                full.any { it != current.original && it.equals(name, ignoreCase = true) } -> CategoryNameError.Duplicate
                else -> null
            }
        if (error != null) {
            dialog.value = current.copy(error = error)
            return
        }
        viewModelScope.launch {
            try {
                pendingOrder.value = null
                val original = current.original
                when {
                    original == null -> preferences.setCategories(full + name)

                    original != name -> {
                        tags.renameCategory(original, name)
                        preferences.setCategories(full.map { if (it == original) name else it })
                    }
                }
                dialog.value = TagsDialog.Categories
            } catch (failure: DomainError.Validation) {
                dialog.value = current.copy(error = CategoryNameError.Store(failure.code))
            } catch (failure: DomainError) {
                eventChannel.send(TagsEvent.Error(failure.code))
            }
        }
    }

    fun askDeleteCategory(name: String) {
        val count = latest.tags.count { it.category == name }
        dialog.value = TagsDialog.ConfirmDeleteCategory(name, count)
    }

    fun confirmDeleteCategory() {
        val current = dialog.value as? TagsDialog.ConfirmDeleteCategory ?: return
        val full = latest.categories
        dialog.value = TagsDialog.Categories
        viewModelScope.launch {
            failing {
                pendingOrder.value = null
                val remaining = full - current.category
                if (current.tagCount > 0) {
                    tags.renameCategory(current.category, TagsConstants.DEFAULT_CATEGORY)
                    val withDefault =
                        if (TagsConstants.DEFAULT_CATEGORY in remaining) {
                            remaining
                        } else {
                            remaining + TagsConstants.DEFAULT_CATEGORY
                        }
                    preferences.setCategories(withDefault)
                } else {
                    preferences.setCategories(remaining)
                }
            }
        }
    }

    fun backToCategories() {
        dialog.value = TagsDialog.Categories
    }

    fun dismissDialog() {
        dialog.value = null
    }

    fun askResetIcons(retry: IconRetry) {
        if (dialog.value == null) dialog.value = TagsDialog.ConfirmResetIcons(retry)
    }

    fun confirmResetIcons() {
        val retry = (dialog.value as? TagsDialog.ConfirmResetIcons)?.retry ?: return
        dialog.value = null
        viewModelScope.launch {
            try {
                retryIconOrReset(retry)
            } catch (error: DomainError) {
                eventChannel.send(TagsEvent.SavedWithoutSettings(error.code))
            }
        }
    }

    private fun resolvedCategory(form: TagForm): String {
        val typed = form.newCategory?.trim()?.takeIf { it.isNotEmpty() } ?: form.category.trim()
        val chosen = typed.ifEmpty { TagsConstants.DEFAULT_CATEGORY }
        return latest.categories.firstOrNull { it.equals(chosen, ignoreCase = true) } ?: chosen
    }

    private fun validate(form: TagForm): Pair<Long?, TagFormError?> {
        val custom = form.customColor
        val raw = form.idText.trim()
        val id = raw.toLongOrNull()?.takeIf { it >= 0 }
        val error =
            when {
                form.name.isBlank() -> TagFormError.NameRequired
                (custom != null && !isHexColor(custom)) || !isHexColor(form.color) -> TagFormError.ColorInvalid
                !form.showId -> null
                raw.isEmpty() && form.isNew -> null
                raw.isEmpty() -> TagFormError.IdRequired
                id == null -> TagFormError.IdInvalid
                else -> null
            }
        return (if (form.showId && error == null) id else null) to error
    }

    private suspend fun failing(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: DomainError) {
            eventChannel.send(TagsEvent.Error(error.code))
        }
    }

    private fun buildState(source: Source, pending: Order?, query: String?, dialog: TagsDialog?): TagsState {
        val categories = orderedCategories(source.preferences.categories, source.tags)
        val shownCategories = pending?.let { orderedCategories(it.categories, source.tags) } ?: categories
        val sections =
            tagSections(source.tags, shownCategories, pending?.tagIds ?: source.preferences.tagOrder, source.usage)
        latest = Latest(source.tags, categories, sections, source.preferences)
        val counts = source.tags.groupingBy { it.category }.eachCount()
        return TagsState(
            load = LoadState.Content,
            search = query,
            sections = sections.matching(query),
            categories = categories.map { CategoryInfo(it, counts[it] ?: 0) },
            tagCount = source.tags.size,
            recentColors = source.preferences.recentColors,
            dialog = dialog,
        )
    }

    private data class Order(val categories: List<String>, val tagIds: List<Long>)

    private data class Source(val tags: List<Tag>, val usage: Map<Long, Long>, val preferences: Preferences)

    private data class Latest(
        val tags: List<Tag> = emptyList(),
        val categories: List<String> = emptyList(),
        val sections: List<TagSection> = emptyList(),
        val preferences: Preferences = Preferences(),
    )
}
