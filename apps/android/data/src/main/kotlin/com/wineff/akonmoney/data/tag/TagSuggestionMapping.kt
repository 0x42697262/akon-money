package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.data.core.CoreSession
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.data.preferences.appStateValues
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.model.TagReason
import com.wineff.akonmoney.domain.model.TagReasonPart
import com.wineff.akonmoney.domain.model.TagRowKind
import com.wineff.akonmoney.domain.model.TagSuggestion
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.ffi.PayeeTagModeInput
import com.wineff.akonmoney.ffi.ReasonPartOut
import com.wineff.akonmoney.ffi.SuggestKindInput
import com.wineff.akonmoney.ffi.SuggestQueryInput
import com.wineff.akonmoney.ffi.SuggestReasonOut
import com.wineff.akonmoney.ffi.SuggestSourceInput
import com.wineff.akonmoney.ffi.SuggestedTagOut
import java.time.LocalDate

internal fun TagQuery.toInput(source: SuggestSourceInput): SuggestQueryInput = SuggestQueryInput(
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
    source = source,
)

internal fun CoreSession.payeeTagMode(): PayeeTagModeInput =
    when (PreferenceCodec.decodePayeeTagMode(appStateValues()[PreferenceKeys.PAYEE_TAG_MODE])) {
        PayeeTagMode.UsualTags -> PayeeTagModeInput.USUAL_TAGS
        PayeeTagMode.MostUsedTag -> PayeeTagModeInput.MOST_USED_TAG
        PayeeTagMode.MostCommonSet -> PayeeTagModeInput.MOST_COMMON_SET
    }

internal fun SuggestedTagOut.toDomain(): TagSuggestion? = reason.toDomain()?.let { TagSuggestion(tagId, it) }

private fun SuggestReasonOut.toDomain(): TagReason? = when (this) {
    SuggestReasonOut.TagName -> TagReason.TagName
    is SuggestReasonOut.LearnedPayee -> TagReason.LearnedPayee(payee, count.toInt(), set)
    is SuggestReasonOut.LearnedPayeeFee -> TagReason.LearnedPayeeFee(payee, count.toInt(), set)
    is SuggestReasonOut.SameItem -> runCatching { LocalDate.parse(date) }.getOrNull()?.let(TagReason::SameItem)
    is SuggestReasonOut.Similar -> TagReason.Similar(note)
    SuggestReasonOut.Store -> TagReason.Store
    is SuggestReasonOut.Merged -> TagReason.Merged(parts.map { it.toDomain() })
}

private fun ReasonPartOut.toDomain(): TagReasonPart = when (this) {
    ReasonPartOut.TagName -> TagReasonPart.TagName
    is ReasonPartOut.Companions -> TagReasonPart.Companions(tags)
    is ReasonPartOut.LearnedPayee -> TagReasonPart.LearnedPayee(payee, count.toInt(), set)
}
