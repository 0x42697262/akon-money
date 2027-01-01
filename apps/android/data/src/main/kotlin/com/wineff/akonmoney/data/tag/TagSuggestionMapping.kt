package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagRowKind
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.ffi.SuggestKindInput
import com.wineff.akonmoney.ffi.SuggestQueryInput
import com.wineff.akonmoney.ffi.SuggestReasonOut
import com.wineff.akonmoney.ffi.SuggestedTagOut
import java.time.LocalDate

internal fun TagQuery.toInput(): SuggestQueryInput = SuggestQueryInput(
    note = note,
    payee = payee,
    kind =
    when (kind) {
        TagRowKind.Item -> SuggestKindInput.ITEM
        TagRowKind.Fee -> SuggestKindInput.FEE
        TagRowKind.Tax -> SuggestKindInput.TAX
        TagRowKind.Service -> SuggestKindInput.SERVICE
    },
    excludeExpenseId = excludeExpenseId,
)

internal fun SuggestedTagOut.toDomain(): TagSuggestion? = reason.toDomain()?.let { TagSuggestion(tagId, it) }

private fun SuggestReasonOut.toDomain(): TagReason? = when (this) {
    SuggestReasonOut.TagName -> TagReason.TagName
    is SuggestReasonOut.LearnedPayee -> TagReason.LearnedPayee(payee, count.toInt())
    is SuggestReasonOut.LearnedPayeeFee -> TagReason.LearnedPayeeFee(payee, count.toInt())
    is SuggestReasonOut.SameItem -> runCatching { LocalDate.parse(date) }.getOrNull()?.let(TagReason::SameItem)
    is SuggestReasonOut.Similar -> TagReason.Similar(note)
    SuggestReasonOut.Store -> TagReason.Store
}
