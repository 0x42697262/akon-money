package com.wineff.akonmoney.domain.model

import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class TagSuggestionTest {
    private val date = LocalDate.of(2026, 12, 20)

    @Test
    fun `a charge row takes one suggested tag, never the run of equal reasons`() {
        val found = listOf(TagSuggestion(FEES, TagReason.TagName), TagSuggestion(BANK_FEES, TagReason.TagName))
        assertEquals(listOf(FEES), found.bestGroup(charge = true).map { it.tagId })
    }

    @Test
    fun `an item row takes one tag by name, and the whole tag set of one past expense`() {
        val named = listOf(TagSuggestion(FEES, TagReason.TagName), TagSuggestion(BANK_FEES, TagReason.TagName))
        assertEquals(listOf(FEES), named.bestGroup(charge = false).map { it.tagId })
        val learned =
            listOf(
                TagSuggestion(FEES, TagReason.LearnedPayee("Meralco", 3)),
                TagSuggestion(BANK_FEES, TagReason.LearnedPayee("Meralco", 3)),
            )
        assertEquals(listOf(FEES), learned.bestGroup(charge = false).map { it.tagId })
        val same =
            listOf(
                TagSuggestion(FEES, TagReason.SameItem(date)),
                TagSuggestion(BANK_FEES, TagReason.SameItem(date)),
                TagSuggestion(OTHER, TagReason.TagName),
            )
        assertEquals(listOf(FEES, BANK_FEES), same.bestGroup(charge = false).map { it.tagId })
        assertEquals(listOf(FEES), same.bestGroup(charge = true).map { it.tagId })
        assertEquals(emptyList(), emptyList<TagSuggestion>().bestGroup(charge = false))
    }

    private companion object {
        const val FEES = 1L
        const val BANK_FEES = 2L
        const val OTHER = 3L
    }
}
