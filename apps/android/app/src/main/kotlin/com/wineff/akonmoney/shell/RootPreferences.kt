package com.wineff.akonmoney.shell

import com.wineff.akonmoney.domain.error.DomainError
import com.wineff.akonmoney.domain.preferences.Preferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.retryWhen

object RootPreferencesConstants {
    const val FIRST_RETRY_DELAY_MILLIS = 1_000L
    const val MAX_RETRY_DELAY_MILLIS = 30_000L
    const val MAX_BACKOFF_DOUBLINGS = 5
}

internal fun rootPreferences(source: Flow<Preferences>): Flow<Preferences> = flow {
    var shown = false
    source
        .onEach { shown = true }
        .retryWhen { cause, attempt ->
            if (cause !is DomainError) return@retryWhen false
            if (!shown) {
                shown = true
                emit(Preferences())
            }
            delay(retryDelayMillis(attempt))
            true
        }.collect { emit(it) }
}

private fun retryDelayMillis(attempt: Long): Long {
    val doublings = attempt.coerceAtMost(RootPreferencesConstants.MAX_BACKOFF_DOUBLINGS.toLong()).toInt()
    return (RootPreferencesConstants.FIRST_RETRY_DELAY_MILLIS shl doublings)
        .coerceAtMost(RootPreferencesConstants.MAX_RETRY_DELAY_MILLIS)
}
