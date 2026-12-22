package com.wineff.akonmoney.ui.feature.insights

import com.wineff.akonmoney.domain.error.DomainError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

private const val SYNTHETIC_FAILURE = "synthetic core failure"

class FailureSwitch(var failing: Boolean = true) {
    fun <T> guard(upstream: Flow<T>): Flow<T> = flow {
        if (failing) throw DomainError.Storage(SYNTHETIC_FAILURE)
        emitAll(upstream)
    }
}
