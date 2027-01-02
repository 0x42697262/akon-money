package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.data.scan.toDomain
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagReasonPart
import com.wineff.akonmoney.domain.model.TagRowKind
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.ffi.ReasonPartOut
import com.wineff.akonmoney.ffi.ReceiptConfirmationOut
import com.wineff.akonmoney.ffi.ReceiptParseOut
import com.wineff.akonmoney.ffi.ReceiptVatOut
import com.wineff.akonmoney.ffi.SuggestKindInput
import com.wineff.akonmoney.ffi.SuggestQueryInput
import com.wineff.akonmoney.ffi.SuggestReasonOut
import com.wineff.akonmoney.ffi.SuggestSourceInput
import com.wineff.akonmoney.ffi.SuggestedTagOut
import org.junit.Test
import java.time.LocalDate
import kotlin.test.assertEquals

class TagSuggestionMappingTest {
    @Test
    fun `a query crosses with its payee and its kind`() {
        assertEquals(
            SuggestQueryInput("Fee · MARIA", "MARIA", SuggestKindInput.FEE, null, SuggestSourceInput.SCAN),
            TagQuery("Fee · MARIA", "MARIA", TagRowKind.Fee).toInput(SuggestSourceInput.SCAN),
        )
        val typed = TagQuery("Grab to office", excludeExpenseId = 2814L).toInput(SuggestSourceInput.EDITOR)
        assertEquals(2814L, typed.excludeExpenseId)
        assertEquals(SuggestSourceInput.EDITOR, typed.source)
        assertEquals(TagRowKind.entries.size, SuggestKindInput.entries.size)
        TagRowKind.entries.forEach { kind ->
            assertEquals(kind.name.uppercase(), TagQuery("", null, kind).toInput(SuggestSourceInput.SCAN).kind.name)
        }
    }

    @Test
    fun `every reason code comes back with its values`() {
        val cases =
            listOf(
                SuggestReasonOut.TagName to TagReason.TagName,
                SuggestReasonOut.LearnedPayee("Meralco", 3u, false) to TagReason.LearnedPayee("Meralco", 3),
                SuggestReasonOut.LearnedPayeeFee("MP2", 4u, false) to TagReason.LearnedPayeeFee("MP2", 4),
                SuggestReasonOut.LearnedPayee("Zed", 7u, true) to TagReason.LearnedPayee("Zed", 7, set = true),
                SuggestReasonOut.LearnedPayeeFee("Zed", 2u, true) to TagReason.LearnedPayeeFee("Zed", 2, set = true),
                SuggestReasonOut.SameItem("2026-12-20") to TagReason.SameItem(LocalDate.of(2026, 12, 20)),
                SuggestReasonOut.Similar("Iced tea large") to TagReason.Similar("Iced tea large"),
                SuggestReasonOut.Store to TagReason.Store,
                SuggestReasonOut.Merged(
                    listOf(
                        ReasonPartOut.TagName,
                        ReasonPartOut.Companions(listOf("CC Payment", "Games")),
                        ReasonPartOut.LearnedPayee("ZED", 8u, true),
                    ),
                ) to
                    TagReason.Merged(
                        listOf(
                            TagReasonPart.TagName,
                            TagReasonPart.Companions(listOf("CC Payment", "Games")),
                            TagReasonPart.LearnedPayee("ZED", 8, set = true),
                        ),
                    ),
            )
        cases.forEach { (out, reason) ->
            assertEquals(TagSuggestion(TAG_ID, reason), SuggestedTagOut(TAG_ID, out).toDomain())
            assertEquals(null, SuggestedTagOut(TAG_ID, SuggestReasonOut.SameItem("not a date")).toDomain())
        }
    }

    @Test
    fun `a confirmation's payee reaches the scan`() {
        val parsed =
            ReceiptParseOut(
                rows = emptyList(),
                currencyCode = "PHP",
                date = null,
                time = null,
                storeName = null,
                totalMinor = null,
                totalSource = null,
                totalPrinted = false,
                rowsSumMinor = null,
                rowsMatchTotal = false,
                cashMinusChangeMinor = null,
                subtotalMinor = null,
                serviceMinor = null,
                taxMinor = null,
                vatMinor = null,
                vat = ReceiptVatOut.NOT_PRINTED,
                discounts = emptyList(),
                lines = emptyList(),
                slip = false,
                confirmation = ReceiptConfirmationOut.TRANSFER,
                payee = "MARIA SANTOS",
                problems = emptyList(),
                rateNeeds = emptyList(),
            )
        assertEquals("MARIA SANTOS", parsed.toDomain().payee)
    }

    private companion object {
        const val TAG_ID = 61L
    }
}
