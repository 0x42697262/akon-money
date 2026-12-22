package com.wineff.akonmoney.domain.currency

import com.wineff.akonmoney.domain.error.DomainError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.time.Duration

class ProvisionalRateRefresher(
    private val refresh: suspend () -> Int,
    private val scope: CoroutineScope,
    private val now: () -> Long,
    private val onFailure: (DomainError) -> Unit,
) {
    private var lastStartedAt: Long? = null
    private var running: Job? = null

    @Synchronized
    fun onForeground() {
        val time = now()
        val last = lastStartedAt
        if (running?.isActive == true) return
        if (last != null && time - last < MIN_INTERVAL.toMillis()) return
        lastStartedAt = time
        running =
            scope.launch {
                try {
                    refresh()
                } catch (error: DomainError) {
                    onFailure(error)
                }
            }
    }

    companion object {
        val MIN_INTERVAL: Duration = Duration.ofDays(1)
    }
}
