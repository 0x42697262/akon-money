package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.icons.IconGroup

@Immutable
data class TagRow(val tag: Tag, val uses: Long)

@Immutable
data class TagSection(val category: String, val rows: List<TagRow>) {
    val allTransfers: Boolean get() = rows.isNotEmpty() && rows.all { it.tag.isTransfer }
}

sealed interface TagsEntry {
    val key: String

    @Immutable
    data class Header(val section: TagSection) : TagsEntry {
        override val key: String get() = TagsConstants.CATEGORY_KEY_PREFIX + section.category
    }

    @Immutable
    data class Row(val row: TagRow) : TagsEntry {
        override val key: String get() = TagsConstants.TAG_KEY_PREFIX + row.tag.id
    }
}

@Immutable
data class CategoryInfo(val name: String, val tagCount: Int)

sealed interface TagFormError {
    data object NameRequired : TagFormError

    data object IdRequired : TagFormError

    data object IdInvalid : TagFormError

    data object ColorInvalid : TagFormError

    data class Store(val message: String) : TagFormError
}

@Immutable
data class TagForm(
    val editingId: Long? = null,
    val name: String = "",
    val category: String = TagsConstants.DEFAULT_CATEGORY,
    val color: String = TagsConstants.DEFAULT_COLOR,
    val isTransfer: Boolean = false,
    val idText: String = "",
    val showId: Boolean = false,
    val uses: Long = 0,
    val newCategory: String? = null,
    val customColor: String? = null,
    val icon: String? = null,
    val error: TagFormError? = null,
    val saving: Boolean = false,
) {
    val isNew: Boolean get() = editingId == null
}

sealed interface CategoryNameError {
    data object Required : CategoryNameError

    data object Duplicate : CategoryNameError

    data class Store(val message: String) : CategoryNameError
}

@Immutable
data class IconPickerState(val query: String = "", val group: IconGroup? = null)

sealed interface TagsDialog {
    data class Editor(val form: TagForm) : TagsDialog

    data class IconPicker(val form: TagForm, val picker: IconPickerState = IconPickerState()) : TagsDialog

    data class ConfirmDeleteTag(val form: TagForm) : TagsDialog

    data object Categories : TagsDialog

    data class CategoryName(val original: String?, val text: String, val error: CategoryNameError? = null) :
        TagsDialog

    data class ConfirmDeleteCategory(val category: String, val tagCount: Int) : TagsDialog
}

@Immutable
data class TagsState(
    val loading: Boolean = true,
    val search: String? = null,
    val sections: List<TagSection> = emptyList(),
    val categories: List<CategoryInfo> = emptyList(),
    val tagCount: Int = 0,
    val dialog: TagsDialog? = null,
) {
    val canReorder: Boolean get() = search.isNullOrBlank()
}

sealed interface TagsEvent {
    data class TagDeleted(val name: String) : TagsEvent

    data class Error(val message: String?) : TagsEvent
}
