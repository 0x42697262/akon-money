package com.wineff.akonmoney.ui.core.state

import com.wineff.akonmoney.domain.error.DomainError
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

class LoadRetry {
    private val requests = MutableStateFlow(0)

    internal val attempts: StateFlow<Int> = requests.asStateFlow()

    fun retry() {
        requests.update { it + 1 }
    }
}

fun <T> Flow<T>.catchDomainError(fallback: (DomainError) -> T): Flow<T> = catch { cause ->
    if (cause !is DomainError) throw cause
    emit(fallback(cause))
}

fun <T> Flow<T>.recoverLoad(retry: LoadRetry, fallback: (DomainError) -> T): Flow<T> {
    val upstream = this
    return flow {
        while (true) {
            val attempt = retry.attempts.value
            var failed = false
            upstream
                .catchDomainError { error ->
                    failed = true
                    fallback(error)
                }.collect { emit(it) }
            if (!failed) return@flow
            retry.attempts.first { it != attempt }
        }
    }
}
