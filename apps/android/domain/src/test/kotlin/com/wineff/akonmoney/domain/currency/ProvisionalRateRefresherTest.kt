package com.wineff.akonmoney.domain.currency

import com.wineff.akonmoney.domain.error.DomainError
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals

private val HOUR: Long = Duration.ofHours(1).toMillis()

class ProvisionalRateRefresherTest {
    private fun TestScope.refresher(
        onFailure: (DomainError) -> Unit = {},
        onRefresh: suspend () -> Int,
    ): ProvisionalRateRefresher = ProvisionalRateRefresher(
        refresh = onRefresh,
        scope = backgroundScope,
        now = { testScheduler.currentTime },
        onFailure = onFailure,
    )

    @Test
    fun theFirstStartRefreshesWithoutWaitingForIt() = runTest {
        var calls = 0
        val refresher = refresher {
            delay(HOUR)
            calls += 1
            1
        }
        refresher.onForeground()
        assertEquals(0, calls)
        advanceTimeBy(HOUR + 1)
        assertEquals(1, calls)
    }

    @Test
    fun returningToTheForegroundRefreshesAtMostOncePerDay() = runTest {
        var calls = 0
        val refresher = refresher { ++calls }
        refresher.onForeground()
        runCurrent()
        advanceTimeBy(ProvisionalRateRefresher.MIN_INTERVAL.toMillis() - HOUR)
        refresher.onForeground()
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(HOUR)
        refresher.onForeground()
        runCurrent()
        assertEquals(2, calls)
        refresher.onForeground()
        runCurrent()
        assertEquals(2, calls)
    }

    @Test
    fun aFailedRefreshDoesNotCrashAndWaitsForTheNextDay() = runTest {
        var calls = 0
        val refresher = refresher {
            calls += 1
            throw DomainError.Storage("disk full")
        }
        refresher.onForeground()
        runCurrent()
        refresher.onForeground()
        runCurrent()
        assertEquals(1, calls)
        advanceTimeBy(ProvisionalRateRefresher.MIN_INTERVAL.toMillis())
        refresher.onForeground()
        runCurrent()
        assertEquals(2, calls)
    }

    @Test
    fun aFailedRefreshIsReported() = runTest {
        val failure = DomainError.Storage("disk full")
        val reported = mutableListOf<DomainError>()
        val refresher = refresher(onRefresh = { throw failure }, onFailure = { reported += it })
        refresher.onForeground()
        runCurrent()
        assertEquals(listOf<DomainError>(failure), reported)
    }

    @Test
    fun aStartWhileARefreshIsRunningDoesNotStartAnother() = runTest {
        var calls = 0
        val refresher = refresher {
            calls += 1
            delay(ProvisionalRateRefresher.MIN_INTERVAL.toMillis() * 2)
            0
        }
        refresher.onForeground()
        runCurrent()
        advanceTimeBy(ProvisionalRateRefresher.MIN_INTERVAL.toMillis() + 1)
        refresher.onForeground()
        runCurrent()
        assertEquals(1, calls)
    }
}
