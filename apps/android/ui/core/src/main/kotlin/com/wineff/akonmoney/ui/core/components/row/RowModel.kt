package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.Preferences
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

object RowConstants {
    const val META_SEPARATOR = " · "
    const val TAG_SEPARATOR = ", "
    const val TIME_PATTERN = "HH:mm"
    const val WEEKDAY_TIME_SEPARATOR = " "
    const val CONTRAST_OFFSET = 0.05f
    val DarkPillText = Color(0xFF111111)
    val LightPillText = Color.White
}

@Immutable
data class ExpenseRowData(
    val id: Long,
    val note: String,
    val tags: List<Tag>,
    val amount: String,
    val time: String?,
    val isTransfer: Boolean,
    val ratePending: Boolean = false,
)

@Immutable
data class RowAppearance(
    val style: RowStyle = RowStyle.TagsFirst,
    val tagIcons: TagIconsMode = TagIconsMode.Circle,
    val emptyNote: EmptyNoteMode = EmptyNoteMode.Default,
    val emptyNoteText: String = "",
) {
    companion object {
        fun of(preferences: Preferences): RowAppearance = RowAppearance(
            style = preferences.rowStyle,
            tagIcons = preferences.tagIconsMode,
            emptyNote = preferences.emptyNoteMode,
            emptyNoteText = preferences.emptyNoteText,
        )
    }
}

val LocalRowAppearance = staticCompositionLocalOf { RowAppearance() }

class RowLabels(
    val untagged: String,
    val noNote: String,
    val transfer: String,
    val ratePending: String,
    val id: (Long) -> String,
)

@Immutable
data class RowBadge(val tag: Tag?)

@Immutable
data class RowPill(val label: String, val tag: Tag?, val withIcon: Boolean)

@Immutable
data class RowNote(val text: String, val placeholder: Boolean)

sealed interface RowLines {
    val mutedAmount: Boolean

    @Immutable
    data class TagsFirst(
        val circle: RowBadge?,
        val pills: List<RowPill>,
        val note: RowNote?,
        val meta: String,
        override val mutedAmount: Boolean,
    ) : RowLines

    @Immutable
    data class NotesFirst(
        val title: String,
        val subtitle: String,
        val badge: RowBadge,
        override val mutedAmount: Boolean,
    ) : RowLines
}

enum class PillText { Light, Dark }

fun rowLines(data: ExpenseRowData, appearance: RowAppearance, showId: Boolean, labels: RowLabels): RowLines =
    when (appearance.style) {
        RowStyle.TagsFirst -> tagsFirst(data, appearance, showId, labels)
        RowStyle.NotesFirst -> notesFirst(data, showId, labels)
    }

private fun tagsFirst(
    data: ExpenseRowData,
    appearance: RowAppearance,
    showId: Boolean,
    labels: RowLabels,
): RowLines.TagsFirst {
    val circle = appearance.tagIcons == TagIconsMode.Circle || appearance.tagIcons == TagIconsMode.Both
    val pillIcons = appearance.tagIcons == TagIconsMode.Pills || appearance.tagIcons == TagIconsMode.Both
    val pills =
        data.tags.map { RowPill(it.name, it, pillIcons) }.ifEmpty { listOf(RowPill(labels.untagged, null, pillIcons)) }
    val meta =
        buildList {
            if (data.isTransfer) add(labels.transfer) else data.time?.let(::add)
            if (data.ratePending) add(labels.ratePending)
            if (showId) add(labels.id(data.id))
        }.joinToString(RowConstants.META_SEPARATOR)
    return RowLines.TagsFirst(
        circle = if (circle) RowBadge(data.tags.firstOrNull()) else null,
        pills = pills,
        note = noteOf(data.note, appearance, labels),
        meta = meta,
        mutedAmount = data.isTransfer,
    )
}

fun RowAppearance.emptyNoteLabel(noNote: String): String? = when (emptyNote) {
    EmptyNoteMode.Default -> noNote
    EmptyNoteMode.Empty -> null
    EmptyNoteMode.Custom -> emptyNoteText.takeIf { it.isNotBlank() } ?: noNote
}

private fun noteOf(note: String, appearance: RowAppearance, labels: RowLabels): RowNote? {
    if (note.isNotBlank()) return RowNote(note, placeholder = false)
    return appearance.emptyNoteLabel(labels.noNote)?.let { RowNote(it, placeholder = true) }
}

private fun notesFirst(data: ExpenseRowData, showId: Boolean, labels: RowLabels): RowLines.NotesFirst {
    val tags = data.tags.joinToString(RowConstants.TAG_SEPARATOR) { it.name }.ifEmpty { labels.untagged }
    val parts =
        buildList {
            if (showId) add(labels.id(data.id))
            add(tags)
            if (data.isTransfer) add(labels.transfer) else data.time?.let(::add)
            if (data.ratePending) add(labels.ratePending)
        }
    return RowLines.NotesFirst(
        title = data.note.ifBlank { data.tags.firstOrNull()?.name ?: labels.noNote },
        subtitle = parts.joinToString(RowConstants.META_SEPARATOR),
        badge = RowBadge(data.tags.firstOrNull()),
        mutedAmount = data.isTransfer,
    )
}

fun pillTextColor(background: Color): PillText {
    val light = contrast(background.luminance(), RowConstants.LightPillText.luminance())
    val dark = contrast(background.luminance(), RowConstants.DarkPillText.luminance())
    return if (light > dark) PillText.Light else PillText.Dark
}

fun PillText.color(): Color = when (this) {
    PillText.Light -> RowConstants.LightPillText
    PillText.Dark -> RowConstants.DarkPillText
}

private fun contrast(first: Float, second: Float): Float =
    (maxOf(first, second) + RowConstants.CONTRAST_OFFSET) / (minOf(first, second) + RowConstants.CONTRAST_OFFSET)

fun clockTime(time: LocalTime, locale: Locale): String =
    time.format(DateTimeFormatter.ofPattern(RowConstants.TIME_PATTERN, locale))

fun weekdayTime(date: LocalDate, time: LocalTime?, locale: Locale): String {
    val weekday = date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
    return time?.let { weekday + RowConstants.WEEKDAY_TIME_SEPARATOR + clockTime(it, locale) } ?: weekday
}
