package com.wineff.akonmoney.domain.model

data class UsualNext(
    val group: String,
    val member: String,
    val note: String,
    val amountMinor: Long,
    val currency: Currency,
    val tagIds: List<Long>,
    val count: Int,
    val withNote: String,
)
