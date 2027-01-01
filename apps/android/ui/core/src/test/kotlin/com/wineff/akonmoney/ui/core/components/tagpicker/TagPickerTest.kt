package com.wineff.akonmoney.ui.core.components.tagpicker

import com.wineff.akonmoney.domain.model.Tag
import com.wineff.akonmoney.domain.model.TagFilterState
import kotlin.test.Test
import kotlin.test.assertEquals

private val FOOD = Tag(1, "Daily Food", "#FF9500", "Food", false)
private val TRANSPORT = Tag(2, "Transport", "#30B0C7", "Other", false)
private val COFFEE = Tag(3, "Coffee", "#A2845E", "Food", false)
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
    fun `in a filter a tap cycles off then only these then hide these then off`() {
        val start = TagPickerState(emptyList())

        val only = start.cycle(COFFEE.id)
        val hidden = only.cycle(COFFEE.id)
        val off = hidden.cycle(COFFEE.id)

        assertEquals(TagFilterState.Include, only.filterState(COFFEE.id))
        assertEquals(TagFilterState.Exclude, hidden.filterState(COFFEE.id))
        assertEquals(TagFilterState.Off, off.filterState(COFFEE.id))
        assertEquals(listOf(COFFEE.id), only.selected)
        assertEquals(emptyList(), hidden.selected)
        assertEquals(listOf(COFFEE.id), hidden.excluded)
        assertEquals(start, off)
    }

    @Test
    fun `removing a chip turns a shown or hidden tag off and the hidden tags keep their order`() {
        val state = TagPickerState(listOf(FOOD.id), excluded = listOf(POWER.id, CONDO.id))

        assertEquals(listOf(POWER, CONDO), excludedTags(GROUPS, state))
        assertEquals(TagPickerState(listOf(FOOD.id), excluded = listOf(CONDO.id)), state.remove(POWER.id))
        assertEquals(TagPickerState(emptyList(), excluded = listOf(POWER.id, CONDO.id)), state.remove(FOOD.id))
    }
}
