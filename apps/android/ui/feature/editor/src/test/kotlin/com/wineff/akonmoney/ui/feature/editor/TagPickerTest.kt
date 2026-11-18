package com.wineff.akonmoney.ui.feature.editor

import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.preferences.RepeatLabel
import kotlin.test.Test
import kotlin.test.assertEquals

private val COOKIES = Tag(10, "Cookies", "#FF9500", "Food", false)
private val CONDO = Tag(11, "Condo dues", "#30B0C7", "Bills", false)
private val POWER = Tag(12, "Electricity", "#30B0C7", "Bills", false)
private val GROUPS =
    listOf(
        TagGroup("Food", listOf(COFFEE, COOKIES, FOOD)),
        TagGroup("Bills", listOf(CONDO, POWER)),
        TagGroup("Other", listOf(TRANSPORT)),
    )

class TagPickerTest {
    @Test
    fun `search matches tag names case-insensitively across categories`() {
        val sections = pickerSections(GROUPS, TagPickerState(emptyList(), query = "CO"))
        assertEquals(listOf("Food", "Bills"), sections.map { it.category })
        assertEquals(listOf(COFFEE, COOKIES), sections[0].tags)
        assertEquals(listOf(CONDO), sections[1].tags)
    }

    @Test
    fun `search on a category name keeps every tag in it`() {
        val sections = pickerSections(GROUPS, TagPickerState(emptyList(), query = "bill"))
        assertEquals(listOf(TagGroup("Bills", listOf(CONDO, POWER))), sections)
    }

    @Test
    fun `a blank search shows every section in the saved category order`() {
        assertEquals(GROUPS, pickerSections(GROUPS, TagPickerState(emptyList(), query = "  ")))
    }

    @Test
    fun `the category filter narrows to one section and combines with search`() {
        val state = TagPickerState(emptyList(), query = "co", category = "Bills")
        assertEquals(listOf(TagGroup("Bills", listOf(CONDO))), pickerSections(GROUPS, state))
        assertEquals(GROUPS.take(1), pickerSections(GROUPS, TagPickerState(emptyList(), category = "Food")))
    }

    @Test
    fun `category chips list only categories with tags and hide for a single one`() {
        val withEmpty = GROUPS + TagGroup("Health", emptyList())
        assertEquals(listOf("Food", "Bills", "Other"), pickerCategories(withEmpty))
        assertEquals(emptyList(), pickerCategories(GROUPS.take(1)))
    }

    @Test
    fun `selection keeps the order of picking and toggles off`() {
        val picked = TagPickerState(listOf(TRANSPORT.id)).toggle(POWER.id).toggle(COFFEE.id)
        assertEquals(listOf(TRANSPORT.id, POWER.id, COFFEE.id), picked.selected)
        assertEquals(listOf(TRANSPORT, POWER, COFFEE), pickedTags(GROUPS, picked))
        assertEquals(listOf(TRANSPORT.id, COFFEE.id), picked.toggle(POWER.id).selected)
        assertEquals(listOf(POWER.id, COFFEE.id), picked.remove(TRANSPORT.id).selected)
    }

    @Test
    fun `the saved picker survives a round trip`() {
        val state = TagPickerState(listOf(3, 1), "co", "Food")
        assertEquals(state, SavedTagPicker.of(state).toState())
    }

    @Test
    fun `repeat chips use the first tag by default and the note otherwise`() {
        assertEquals(
            RepeatChipLabel.FirstTag(TRANSPORT, "₱245"),
            repeatChipLabel("Grab to office", listOf(TRANSPORT, FOOD), "₱245", RepeatLabel.FirstTag),
        )
        assertEquals(
            RepeatChipLabel.Note("Grab to office", "₱245"),
            repeatChipLabel("Grab to office", listOf(TRANSPORT), "₱245", RepeatLabel.Note),
        )
        assertEquals(
            RepeatChipLabel.Note("Lunch", "₱95"),
            repeatChipLabel("Lunch", emptyList(), "₱95", RepeatLabel.FirstTag),
        )
        assertEquals(RepeatChipLabel.Note(null, "₱95"), repeatChipLabel("  ", emptyList(), "₱95", RepeatLabel.FirstTag))
    }
}
