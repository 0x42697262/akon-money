package com.wineff.akonmoney.ui.feature.tags

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TagsMappersTest {
    private val sections =
        tagSections(SAMPLE_TAGS, listOf("Food", "Bills", "Banking", "Trips"), emptyList(), SAMPLE_USAGE)

    @Test
    fun `extra categories follow the saved ones alphabetically`() {
        assertEquals(
            listOf("Bills", "Food", "Banking", "Trips"),
            orderedCategories(listOf("Bills", "Food", "Bills"), SAMPLE_TAGS),
        )
    }

    @Test
    fun `entries list each header before its rows with stable keys`() {
        val keys = sections.entries().map { it.key }
        assertEquals(listOf("category:Food", "tag:3", "tag:0", "tag:1", "category:Bills"), keys.take(5))
    }

    @Test
    fun `a tag only moves inside its own category`() {
        assertEquals(listOf(0L, 3, 1), sections.moving("tag:0", "tag:3")?.first()?.rows?.map { it.tag.id })
        assertNull(sections.moving("tag:0", "tag:12"))
        assertNull(sections.moving("tag:0", "category:Food"))
        assertNull(sections.moving("tag:0", "tag:0"))
    }

    @Test
    fun `a category moves to the place of the block it is dragged over`() {
        assertEquals(
            listOf("Bills", "Food", "Banking", "Trips"),
            sections.moving("category:Food", "tag:15")?.map { it.category },
        )
        assertEquals(
            listOf("Food", "Bills", "Trips", "Banking"),
            sections.moving("category:Trips", "category:Banking")?.map { it.category },
        )
        assertNull(sections.moving("category:Food", "tag:1"))
    }

    @Test
    fun `visible order fills only the slots of visible categories`() {
        assertEquals(
            listOf("Bills", "Shopping", "Food", "Custom"),
            withVisibleOrder(listOf("Food", "Shopping", "Bills", "Custom"), listOf("Bills", "Food")),
        )
    }

    @Test
    fun `hex colors need six digits`() {
        assertTrue(isHexColor("#a2845e"))
        assertTrue(isHexColor("A2845E"))
        assertFalse(isHexColor("#12AB"))
        assertFalse(isHexColor("#GGGGGG"))
        assertEquals("#A2845E", normalizedHex(" a2845e "))
    }
}
