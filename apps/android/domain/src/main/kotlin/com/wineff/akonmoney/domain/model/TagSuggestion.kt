package com.wineff.akonmoney.domain.model

import java.io.Serializable
import java.time.LocalDate

enum class TagRowKind { Item, Fee, Tax, Service }

data class TagQuery(
    val note: String,
    val payee: String? = null,
    val kind: TagRowKind = TagRowKind.Item,
    val excludeExpenseId: Long? = null,
)

sealed interface TagReason : Serializable {
    data object TagName : TagReason {
        private const val serialVersionUID: Long = 1L
    }

    data class LearnedPayee(val payee: String, val count: Int, val set: Boolean = false) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class LearnedPayeeFee(val payee: String, val count: Int, val set: Boolean = false) : TagReason {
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

    data class Merged(val parts: List<TagReasonPart>) : TagReason {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }
}

sealed interface TagReasonPart : Serializable {
    data object TagName : TagReasonPart {
        private const val serialVersionUID: Long = 1L
    }

    data class Companions(val tags: List<String>) : TagReasonPart {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }

    data class LearnedPayee(val payee: String, val count: Int, val set: Boolean = false) : TagReasonPart {
        private companion object {
            private const val serialVersionUID: Long = 1L
        }
    }
}

data class TagSuggestion(val tagId: Long, val reason: TagReason)

val TagReason.isPayeeSet: Boolean
    get() =
        (this is TagReason.LearnedPayee && set) ||
            (this is TagReason.LearnedPayeeFee && set) ||
            this is TagReason.Merged

fun List<TagSuggestion>.payeeSet(): List<TagSuggestion> {
    val first = firstOrNull()?.takeIf { it.reason.isPayeeSet } ?: return emptyList()
    return takeWhile { it.reason == first.reason }
}

fun List<TagSuggestion>.bestGroup(charge: Boolean): List<TagSuggestion> {
    val set = payeeSet()
    val best = firstOrNull() ?: return emptyList()
    val oneExpense =
        best.reason is TagReason.SameItem || best.reason is TagReason.Similar || best.reason == TagReason.Store
    return when {
        set.isNotEmpty() -> set
        charge || !oneExpense -> listOf(best)
        else -> takeWhile { it.reason == best.reason }
    }
}

fun ScanRowKind.tagKind(confirmation: Boolean): TagRowKind = when (this) {
    ScanRowKind.Item -> TagRowKind.Item
    ScanRowKind.Tax -> TagRowKind.Tax
    ScanRowKind.Service -> if (confirmation) TagRowKind.Fee else TagRowKind.Service
}
