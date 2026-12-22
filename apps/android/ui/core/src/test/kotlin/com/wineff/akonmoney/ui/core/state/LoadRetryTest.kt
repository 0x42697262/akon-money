package com.wineff.akonmoney.ui.core.state

import com.wineff.akonmoney.domain.error.DomainError
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private const val LOADED = "loaded"
private const val FAILED = "failed"

class LoadRetryTest {
    @Test
    fun `a domain error becomes the fallback value instead of ending the flow with an exception`() = runTest {
        val retry = LoadRetry()
        val upstream = flow<String> { throw DomainError.Storage("synthetic failure") }

        val values = upstream.recoverLoad(retry) { FAILED }.take(1).toList()

        assertEquals(listOf(FAILED), values)
    }

    @Test
    fun `retry collects the upstream again`() = runTest {
        val retry = LoadRetry()
        var failing = true
        val upstream =
            flow {
                if (failing) throw DomainError.Storage("synthetic failure")
                emit(LOADED)
            }
        val seen = mutableListOf<String>()
        val job = launch { upstream.recoverLoad(retry) { FAILED }.take(2).toList(seen) }
        runCurrent()
        assertEquals(listOf(FAILED), seen)
        failing = false
        retry.retry()
        job.join()

        assertEquals(listOf(FAILED, LOADED), seen)
    }

    @Test
    fun `an upstream that completes normally ends the flow without waiting for a retry`() = runTest {
        val retry = LoadRetry()

        val values = flow { emit(LOADED) }.recoverLoad(retry) { FAILED }.toList()

        assertEquals(listOf(LOADED), values)
    }

    @Test
    fun `errors that are not domain errors still propagate`() = runTest {
        val retry = LoadRetry()
        val upstream = flow<String> { throw IllegalStateException("programming error") }

        assertFailsWith<IllegalStateException> { upstream.recoverLoad(retry) { FAILED }.take(1).toList() }
    }
}
