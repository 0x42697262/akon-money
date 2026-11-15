package com.wineff.akonmoney.domain.model

data class Tag(val id: Long, val name: String, val color: String, val category: String, val isTransfer: Boolean)

data class TagDraft(
    val name: String,
    val color: String,
    val category: String,
    val isTransfer: Boolean,
    val id: Long? = null,
)
