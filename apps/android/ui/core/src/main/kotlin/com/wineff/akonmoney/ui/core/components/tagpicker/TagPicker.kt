package com.wineff.akonmoney.ui.core.components.tagpicker

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagFilterState
import java.io.Serializable

@Immutable
data class TagGroup(val category: String, val tags: List<Tag>)

@Immutable
data class TagPickerState(
    val selected: List<Long>,
    val query: String = "",
    val category: String? = null,
    val excluded: List<Long> = emptyList(),
) {
    fun toggle(tagId: Long): TagPickerState =
        copy(selected = if (tagId in selected) selected - tagId else selected + tagId)

    fun cycle(tagId: Long): TagPickerState = when (filterState(tagId)) {
        TagFilterState.Off -> copy(selected = selected + tagId)
        TagFilterState.Include -> copy(selected = selected - tagId, excluded = excluded + tagId)
        TagFilterState.Exclude -> copy(excluded = excluded - tagId)
    }

    fun filterState(tagId: Long): TagFilterState = when (tagId) {
        in selected -> TagFilterState.Include
        in excluded -> TagFilterState.Exclude
        else -> TagFilterState.Off
    }

    fun remove(tagId: Long): TagPickerState = copy(selected = selected - tagId, excluded = excluded - tagId)

    fun withQuery(text: String): TagPickerState = copy(query = text)

    fun withCategory(name: String?): TagPickerState = copy(category = name)
}

data class SavedTagPicker(val selected: ArrayList<Long>, val query: String, val category: String?) : Serializable {
    fun toState(): TagPickerState = TagPickerState(selected.toList(), query, category)

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(state: TagPickerState): SavedTagPicker =
            SavedTagPicker(ArrayList(state.selected), state.query, state.category)
    }
}

fun tagGroups(tags: List<Tag>, categoryOrder: List<String>): List<TagGroup> {
    val byCategory = tags.groupBy { it.category }
    val ordered = categoryOrder.filter { it in byCategory } + byCategory.keys.filterNot { it in categoryOrder }.sorted()
    return ordered.map { TagGroup(it, byCategory.getValue(it).sortedBy { tag -> tag.name.lowercase() }) }
}

fun pickerCategories(groups: List<TagGroup>): List<String> =
    groups.filter { it.tags.isNotEmpty() }.map { it.category }.takeIf { it.size > 1 }.orEmpty()

fun pickerSections(groups: List<TagGroup>, state: TagPickerState): List<TagGroup> {
    val query = state.query.trim()
    return groups
        .filter { state.category == null || it.category == state.category }
        .map { group ->
            val categoryMatches = group.category.contains(query, ignoreCase = true)
            TagGroup(
                group.category,
                group.tags.filter {
                    categoryMatches || it.name.contains(query, ignoreCase = true)
                },
            )
        }.filter { it.tags.isNotEmpty() }
}

fun excludedTags(groups: List<TagGroup>, state: TagPickerState): List<Tag> {
    val byId = groups.flatMap { it.tags }.associateBy { it.id }
    return state.excluded.mapNotNull { byId[it] }
}

fun pickedTags(groups: List<TagGroup>, state: TagPickerState): List<Tag> {
    val byId = groups.flatMap { it.tags }.associateBy { it.id }
    return state.selected.mapNotNull { byId[it] }
}
