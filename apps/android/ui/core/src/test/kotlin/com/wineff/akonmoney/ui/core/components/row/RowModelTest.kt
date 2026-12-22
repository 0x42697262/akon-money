package com.wineff.akonmoney.ui.core.components.row

import androidx.compose.ui.graphics.Color
import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.EmptyNoteMode
import com.wineff.akonmoney.domain.preferences.RowStyle
import com.wineff.akonmoney.domain.preferences.TagIconsMode
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

private val FOOD = Tag(1, "Eating Out", "#FF9500", "Food", false)
private val DATE = Tag(2, "Date", "#AF52DE", "Other", false)
private val SAVINGS = Tag(3, "Savings", "#5856D6", "Banking", true)
private val LABELS =
    RowLabels(
        untagged = "Untagged",
        noNote = "No note",
        transfer = "transfer",
        ratePending = "rate pending",
        id = { "#$it" },
    )

private fun row(
    note: String = "Dinner date",
    tags: List<Tag> = listOf(FOOD, DATE),
    time: String? = "19:42",
    transfer: Boolean = false,
    ratePending: Boolean = false,
) = ExpenseRowData(
    id = 2166,
    note = note,
    tags = tags,
    amount = "₱1,128.75",
    time = time,
    isTransfer = transfer,
    ratePending = ratePending,
)

private fun tagsFirst(
    data: ExpenseRowData,
    icons: TagIconsMode = TagIconsMode.Circle,
    emptyNote: EmptyNoteMode = EmptyNoteMode.Default,
    customText: String = "",
    showId: Boolean = false,
): RowLines.TagsFirst = assertIs(
    rowLines(data, RowAppearance(RowStyle.TagsFirst, icons, emptyNote, customText), showId, LABELS),
)

class RowModelTest {
    @Test
    fun `tags first shows every tag as a pill in its own order and the note under them`() {
        val lines = tagsFirst(row())
        assertEquals(listOf("Eating Out", "Date"), lines.pills.map { it.label })
        assertEquals(listOf(FOOD, DATE), lines.pills.map { it.tag })
        assertEquals(RowNote("Dinner date", placeholder = false), lines.note)
        assertEquals("19:42", lines.meta)
        assertEquals(false, lines.mutedAmount)
    }

    @Test
    fun `the circle takes the first tag and icons follow the tag icons mode`() {
        assertEquals(RowBadge(FOOD), tagsFirst(row(), TagIconsMode.Circle).circle)
        assertEquals(listOf(false, false), tagsFirst(row(), TagIconsMode.Circle).pills.map { it.withIcon })

        val pills = tagsFirst(row(), TagIconsMode.Pills)
        assertNull(pills.circle)
        assertEquals(listOf(true, true), pills.pills.map { it.withIcon })

        val both = tagsFirst(row(), TagIconsMode.Both)
        assertEquals(RowBadge(FOOD), both.circle)
        assertEquals(listOf(true, true), both.pills.map { it.withIcon })

        val off = tagsFirst(row(), TagIconsMode.Off)
        assertNull(off.circle)
        assertEquals(listOf(false, false), off.pills.map { it.withIcon })
    }

    @Test
    fun `untagged rows get a grey untagged pill and a neutral circle`() {
        val lines = tagsFirst(row(tags = emptyList()), TagIconsMode.Both)
        assertEquals(listOf(RowPill("Untagged", null, withIcon = true)), lines.pills)
        assertEquals(RowBadge(null), lines.circle)
    }

    @Test
    fun `an empty note follows the empty note setting`() {
        assertEquals(RowNote("No note", placeholder = true), tagsFirst(row(note = " ")).note)
        assertNull(tagsFirst(row(note = ""), emptyNote = EmptyNoteMode.Empty).note)
        assertEquals(
            RowNote("—", placeholder = true),
            tagsFirst(row(note = ""), emptyNote = EmptyNoteMode.Custom, customText = "—").note,
        )
        assertEquals(
            RowNote("No note", placeholder = true),
            tagsFirst(row(note = ""), emptyNote = EmptyNoteMode.Custom, customText = "  ").note,
        )
        assertEquals(
            RowNote("Real note", placeholder = false),
            tagsFirst(row(note = "Real note"), emptyNote = EmptyNoteMode.Empty).note,
        )
    }

    @Test
    fun `transfers show transfer under a muted amount and ids go after the time`() {
        val transfer = tagsFirst(row(tags = listOf(SAVINGS), transfer = true))
        assertEquals("transfer", transfer.meta)
        assertEquals(true, transfer.mutedAmount)
        assertEquals("19:42 · #2166", tagsFirst(row(), showId = true).meta)
        assertEquals("transfer · #2166", tagsFirst(row(transfer = true), showId = true).meta)
        assertEquals("19:42 · rate pending", tagsFirst(row(ratePending = true)).meta)
        assertEquals("", tagsFirst(row(time = null)).meta)
    }

    @Test
    fun `notes first keeps the classic title and subtitle`() {
        val appearance = RowAppearance(RowStyle.NotesFirst, TagIconsMode.Off, EmptyNoteMode.Empty, "")
        val classic = assertIs<RowLines.NotesFirst>(rowLines(row(), appearance, showId = false, labels = LABELS))
        assertEquals("Dinner date", classic.title)
        assertEquals("Eating Out, Date · 19:42", classic.subtitle)
        assertEquals(RowBadge(FOOD), classic.badge)

        val noNote = assertIs<RowLines.NotesFirst>(rowLines(row(note = ""), appearance, false, LABELS))
        assertEquals("Eating Out", noNote.title)
        val bare =
            assertIs<RowLines.NotesFirst>(rowLines(row(note = "", tags = emptyList()), appearance, false, LABELS))
        assertEquals("No note", bare.title)
        assertEquals("Untagged · 19:42", bare.subtitle)

        val transfer =
            assertIs<RowLines.NotesFirst>(
                rowLines(row(tags = listOf(SAVINGS), transfer = true), appearance, showId = true, labels = LABELS),
            )
        assertEquals("#2166 · Savings · transfer", transfer.subtitle)
        assertEquals(true, transfer.mutedAmount)
        val pending = assertIs<RowLines.NotesFirst>(rowLines(row(ratePending = true), appearance, false, LABELS))
        assertEquals("Eating Out, Date · 19:42 · rate pending", pending.subtitle)
    }

    @Test
    fun `pill text picks whichever of white or near black contrasts more`() {
        assertEquals(PillText.Dark, pillTextColor(Color(0xFFFF9500)))
        assertEquals(PillText.Dark, pillTextColor(Color(0xFF30B0C7)))
        assertEquals(PillText.Light, pillTextColor(Color(0xFF5856D6)))
        assertEquals(PillText.Light, pillTextColor(Color(0xFF1C1B1F)))
        assertEquals(PillText.Dark, pillTextColor(Color(0xFFFFFFFF)))
        assertEquals(PillText.Dark, pillTextColor(Color(0xFF8E8E93)))
    }

    @Test
    fun `week and month grouping show the weekday before the time`() {
        val saturday = LocalDate.of(2026, 11, 14)
        assertEquals("Sat 12:20", weekdayTime(saturday, LocalTime.of(12, 20), Locale.US, is24Hour = true))
        assertEquals(
            "Thu 01:10",
            weekdayTime(LocalDate.of(2026, 11, 12), LocalTime.of(1, 10), Locale.US, is24Hour = true),
        )
        assertEquals("Sat", weekdayTime(saturday, null, Locale.US, is24Hour = true))
        assertEquals("08:05", clockTime(LocalTime.of(8, 5), Locale.US, is24Hour = true))
        assertEquals("8:05 AM", clockTime(LocalTime.of(8, 5), Locale.US, is24Hour = false))
        assertEquals(
            "Thu 1:10 AM",
            weekdayTime(LocalDate.of(2026, 11, 12), LocalTime.of(1, 10), Locale.US, is24Hour = false),
        )
    }
}
