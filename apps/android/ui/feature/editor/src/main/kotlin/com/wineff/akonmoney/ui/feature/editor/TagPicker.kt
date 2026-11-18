package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import java.io.Serializable

@Immutable
data class TagPickerState(val selected: List<Long>, val query: String = "", val category: String? = null) {
    fun toggle(tagId: Long): TagPickerState =
        copy(selected = if (tagId in selected) selected - tagId else selected + tagId)

    fun remove(tagId: Long): TagPickerState = copy(selected = selected - tagId)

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

fun pickedTags(groups: List<TagGroup>, state: TagPickerState): List<Tag> {
    val byId = groups.flatMap { it.tags }.associateBy { it.id }
    return state.selected.mapNotNull { byId[it] }
}

@Immutable
sealed interface RepeatChipLabel {
    val amount: String

    data class FirstTag(val tag: Tag, override val amount: String) : RepeatChipLabel

    data class Note(val note: String?, override val amount: String) : RepeatChipLabel
}

fun repeatChipLabel(note: String, tags: List<Tag>, amount: String, mode: RepeatLabel): RepeatChipLabel {
    val first = tags.firstOrNull()
    return if (mode == RepeatLabel.FirstTag && first != null) {
        RepeatChipLabel.FirstTag(first, amount)
    } else {
        RepeatChipLabel.Note(note.trim().ifBlank { null }, amount)
    }
}
