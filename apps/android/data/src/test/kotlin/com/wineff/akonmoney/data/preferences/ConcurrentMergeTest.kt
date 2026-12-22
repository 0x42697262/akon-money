package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.ffi.AppStateEntryOut
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.BrokenBarrierException
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals

private const val READ_OVERLAP_MILLIS = 500L

private class OverlappingReadsStore : FakeStore() {
    private val bothRead = CyclicBarrier(2)

    override fun listAppState(): List<AppStateEntryOut> {
        val snapshot = synchronized(this) { super.listAppState() }
        try {
            bothRead.await(READ_OVERLAP_MILLIS, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            Unit
        } catch (_: BrokenBarrierException) {
            Unit
        }
        return snapshot
    }

    @Synchronized
    override fun putAppState(key: String, value: String): AppStateEntryOut = super.putAppState(key, value)
}

class ConcurrentMergeTest {
    @Test
    fun `two tag icon updates that overlap both land`() = runBlocking {
        val store = OverlappingReadsStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, Dispatchers.IO))

        listOf(
            async { repository.setTagIcon(3, "coffee") },
            async { repository.setTagIcon(12, "local_cafe") },
        ).awaitAll()

        assertEquals("""{"3":"coffee","12":"local_cafe"}""", store.appState[PreferenceKeys.TAG_ICONS])
    }
}
