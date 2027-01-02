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

    @Test
    fun `a payee set is taken whole on every row, and only the set`() {
        val set = TagReason.LearnedPayee("Zed", 7, set = true)
        val found =
            listOf(
                TagSuggestion(FEES, set),
                TagSuggestion(BANK_FEES, set),
                TagSuggestion(OTHER, TagReason.Similar("Zed Cruz")),
            )
        assertEquals(listOf(FEES, BANK_FEES), found.bestGroup(charge = false).map { it.tagId })
        val fee = TagReason.LearnedPayeeFee("Zed", 2, set = true)
        val fees = listOf(TagSuggestion(FEES, fee), TagSuggestion(BANK_FEES, fee))
        assertEquals(listOf(FEES, BANK_FEES), fees.bestGroup(charge = true).map { it.tagId })
        val single = listOf(TagSuggestion(FEES, TagReason.LearnedPayee("Zed", 7)), TagSuggestion(OTHER, set))
        assertEquals(listOf(FEES), single.bestGroup(charge = false).map { it.tagId })
    }

    @Test
    fun `a named tag merged with its companions is taken whole, and kept first by the editor`() {
        val merged =
            TagReason.Merged(listOf(TagReasonPart.TagName, TagReasonPart.Companions(listOf("CC Payment"))))
        val found =
            listOf(
                TagSuggestion(FEES, merged),
                TagSuggestion(BANK_FEES, merged),
                TagSuggestion(OTHER, TagReason.Similar("Zed Cruz")),
            )
        assertEquals(listOf(FEES, BANK_FEES), found.bestGroup(charge = false).map { it.tagId })
        assertEquals(listOf(FEES, BANK_FEES), found.payeeSet().map { it.tagId })
    }

    private companion object {
        const val FEES = 1L
        const val BANK_FEES = 2L
        const val OTHER = 3L
    }
}
