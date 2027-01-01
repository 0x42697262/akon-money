package com.wineff.akonmoney.domain.model

import java.io.Serializable
import java.time.LocalDate

enum class TagRowKind { Item, Fee, Tax, Service }

data class TagQuery(val note: String, val payee: String? = null, val kind: TagRowKind = TagRowKind.Item)

sealed interface TagReason : Serializable {
    data object TagName : TagReason {
        private const val serialVersionUID: Long = 1L
    }

    data class LearnedPayee(val payee: String, val count: Int) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class LearnedPayeeFee(val payee: String, val count: Int) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class SameItem(val date: LocalDate) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class Similar(val note: String) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data object Store : TagReason {
        private const val serialVersionUID: Long = 1L
    }
}

data class TagSuggestion(val tagId: Long, val reason: TagReason)

fun List<TagSuggestion>.bestGroup(): List<TagSuggestion> {
    val best = firstOrNull()?.reason ?: return emptyList()
    return takeWhile { it.reason == best }
}

fun ScanRowKind.tagKind(confirmation: Boolean): TagRowKind = when (this) {
    ScanRowKind.Item -> TagRowKind.Item
    ScanRowKind.Tax -> TagRowKind.Tax
    ScanRowKind.Service -> if (confirmation) TagRowKind.Fee else TagRowKind.Service
}
