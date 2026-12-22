package com.wineff.akonmoney.ui.feature.tags

import com.wineff.akonmoney.ui.core.icons.IconGroup
import java.io.Serializable

internal data class SavedTagForm(
    val editingId: Long?,
    val name: String,
    val category: String,
    val color: String,
    val isTransfer: Boolean,
    val idText: String,
    val showId: Boolean,
    val uses: Long,
    val newCategory: String?,
    val customColor: String?,
    val icon: String?,
) : Serializable {
    fun toForm(): TagForm = TagForm(
        editingId = editingId,
        name = name,
        category = category,
        color = color,
        isTransfer = isTransfer,
        idText = idText,
        showId = showId,
        uses = uses,
        newCategory = newCategory,
        customColor = customColor,
        icon = icon,
    )

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(form: TagForm): SavedTagForm = SavedTagForm(
            editingId = form.editingId,
            name = form.name,
            category = form.category,
            color = form.color,
            isTransfer = form.isTransfer,
            idText = form.idText,
            showId = form.showId,
            uses = form.uses,
            newCategory = form.newCategory,
            customColor = form.customColor,
            icon = form.icon,
        )
    }
}

internal data class SavedIconRetry(val tagId: Long, val icon: String?) : Serializable {
    fun toRetry(): IconRetry = IconRetry(tagId, icon)

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(retry: IconRetry): SavedIconRetry = SavedIconRetry(retry.tagId, retry.icon)
    }
}

internal enum class SavedDialogKind {
    Editor,
    IconPicker,
    ColorPicker,
    ConfirmDeleteTag,
    Categories,
    CategoryName,
    ConfirmDeleteCategory,
    ConfirmResetIcons,
}

internal data class SavedTagsDialog(
    val kind: SavedDialogKind,
    val form: SavedTagForm? = null,
    val text: String = "",
    val color: String? = null,
    val original: String? = null,
    val iconGroup: IconGroup? = null,
    val segment: ColorSegment? = null,
    val count: Int = 0,
    val iconRetry: SavedIconRetry? = null,
) : Serializable {
    fun toDialog(): TagsDialog? = when (kind) {
        SavedDialogKind.Categories -> TagsDialog.Categories
        SavedDialogKind.CategoryName -> TagsDialog.CategoryName(original, text)
        SavedDialogKind.ConfirmDeleteCategory -> original?.let { TagsDialog.ConfirmDeleteCategory(it, count) }
        SavedDialogKind.ConfirmResetIcons -> iconRetry?.let { TagsDialog.ConfirmResetIcons(it.toRetry()) }
        else -> form?.toForm()?.let(::formDialog)
    }

    private fun formDialog(restored: TagForm): TagsDialog? = when (kind) {
        SavedDialogKind.Editor -> TagsDialog.Editor(restored)
        SavedDialogKind.IconPicker -> TagsDialog.IconPicker(restored, IconPickerState(text, iconGroup))
        SavedDialogKind.ColorPicker -> TagsDialog.ColorPicker(restored, colorPicker(restored))
        SavedDialogKind.ConfirmDeleteTag -> TagsDialog.ConfirmDeleteTag(restored)
        else -> null
    }

    private fun colorPicker(form: TagForm): ColorPickerState =
        ColorPickerState.of(color ?: form.color).copy(hexText = text, segment = segment ?: ColorSegment.Grid)

    companion object {
        private const val serialVersionUID: Long = 1L

        fun of(dialog: TagsDialog?): SavedTagsDialog? = when (dialog) {
            null -> null

            is TagsDialog.Editor -> SavedTagsDialog(SavedDialogKind.Editor, SavedTagForm.of(dialog.form))

            is TagsDialog.IconPicker ->
                SavedTagsDialog(
                    kind = SavedDialogKind.IconPicker,
                    form = SavedTagForm.of(dialog.form),
                    text = dialog.picker.query,
                    iconGroup = dialog.picker.group,
                )

            is TagsDialog.ColorPicker ->
                SavedTagsDialog(
                    kind = SavedDialogKind.ColorPicker,
                    form = SavedTagForm.of(dialog.form),
                    text = dialog.picker.hexText,
                    color = dialog.picker.hex,
                    segment = dialog.picker.segment,
                )

            is TagsDialog.ConfirmDeleteTag ->
                SavedTagsDialog(SavedDialogKind.ConfirmDeleteTag, SavedTagForm.of(dialog.form))

            TagsDialog.Categories -> SavedTagsDialog(SavedDialogKind.Categories)

            is TagsDialog.CategoryName ->
                SavedTagsDialog(SavedDialogKind.CategoryName, text = dialog.text, original = dialog.original)

            is TagsDialog.ConfirmDeleteCategory ->
                SavedTagsDialog(
                    kind = SavedDialogKind.ConfirmDeleteCategory,
                    original = dialog.category,
                    count = dialog.tagCount,
                )

            is TagsDialog.ConfirmResetIcons ->
                SavedTagsDialog(SavedDialogKind.ConfirmResetIcons, iconRetry = SavedIconRetry.of(dialog.retry))
        }
    }
}
