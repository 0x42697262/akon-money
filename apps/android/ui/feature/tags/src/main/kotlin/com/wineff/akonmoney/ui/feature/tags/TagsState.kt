package com.wineff.akonmoney.ui.feature.tags

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.color.ColorMath
import com.wineff.akonmoney.domain.color.Hsv
import com.wineff.akonmoney.domain.color.Rgb
import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.error.ErrorCode
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.ui.core.icons.IconGroup
import com.wineff.akonmoney.ui.core.state.LoadState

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

    data class Store(val code: ErrorCode) : TagFormError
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

    data class Store(val code: ErrorCode) : CategoryNameError
}

@Immutable
data class IconPickerState(val query: String = "", val group: IconGroup? = null)

enum class ColorSegment { Grid, Spectrum, Sliders }

@Immutable
data class ColorPickerState(
    val rgb: Rgb,
    val hsv: Hsv,
    val hexText: String,
    val segment: ColorSegment = ColorSegment.Grid,
) {
    val hexValid: Boolean get() = ColorMath.parseHex(hexText) != null

    val hex: String get() = ColorMath.hex(rgb)

    fun picking(color: Rgb): ColorPickerState {
        val next = ColorMath.hsv(color)
        val hue = if (next.saturation == 0f) hsv.hue else next.hue
        val saturation = if (next.value == 0f) hsv.saturation else next.saturation
        return copy(rgb = color, hsv = Hsv(hue, saturation, next.value), hexText = ColorMath.hex(color))
    }

    fun dragging(target: Hsv): ColorPickerState {
        val clamped = Hsv.clamped(target.hue, target.saturation, target.value)
        val color = ColorMath.rgb(clamped)
        return copy(rgb = color, hsv = clamped, hexText = ColorMath.hex(color))
    }

    fun typing(text: String): ColorPickerState =
        ColorMath.parseHex(text)?.let { picking(it).copy(hexText = text) } ?: copy(hexText = text)

    companion object {
        fun of(hex: String): ColorPickerState {
            val color = ColorMath.parseHex(hex) ?: checkNotNull(ColorMath.parseHex(TagsConstants.DEFAULT_COLOR))
            return ColorPickerState(color, ColorMath.hsv(color), ColorMath.hex(color))
        }
    }
}

@Immutable
data class IconRetry(val tagId: Long, val icon: String?)

sealed interface TagsDialog {
    data class Editor(val form: TagForm) : TagsDialog

    data class IconPicker(val form: TagForm, val picker: IconPickerState = IconPickerState()) : TagsDialog

    data class ColorPicker(val form: TagForm, val picker: ColorPickerState) : TagsDialog

    data class ConfirmDeleteTag(val form: TagForm) : TagsDialog

    data object Categories : TagsDialog

    data class CategoryName(val original: String?, val text: String, val error: CategoryNameError? = null) :
        TagsDialog

    data class ConfirmDeleteCategory(val category: String, val tagCount: Int) : TagsDialog

    data class ConfirmResetIcons(val retry: IconRetry) : TagsDialog
}

@Immutable
data class TagsState(
    val load: LoadState = LoadState.Loading,
    val search: String? = null,
    val sections: List<TagSection> = emptyList(),
    val categories: List<CategoryInfo> = emptyList(),
    val tagCount: Int = 0,
    val recentColors: List<String> = emptyList(),
    val dialog: TagsDialog? = null,
) {
    val canReorder: Boolean get() = search.isNullOrBlank()
}

sealed interface TagsEvent {
    data class TagDeleted(val name: String) : TagsEvent

    data class Error(val code: ErrorCode) : TagsEvent

    data class SavedWithoutSettings(val cause: DomainError) : TagsEvent

    data class IconsUnreadable(val retry: IconRetry) : TagsEvent

    data object IconsReset : TagsEvent
}
