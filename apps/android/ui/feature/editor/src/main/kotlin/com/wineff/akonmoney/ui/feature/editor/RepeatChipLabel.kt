package com.wineff.akonmoney.ui.feature.editor

import androidx.compose.runtime.Immutable
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.RepeatLabel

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
