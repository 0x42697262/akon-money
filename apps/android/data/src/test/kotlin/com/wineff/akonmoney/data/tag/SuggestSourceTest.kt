package com.wineff.akonmoney.data.tag

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.scan.ScanRepositoryImpl
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.ffi.SuggestSourceInput
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SUGGESTION_LIMIT = 3

class SuggestSourceTest {
    @Test
    fun `the editor asks as the editor and every scan row as a scan`() = runTest {
        val store = FakeStore()
        val runner = fakeRunner(store, StandardTestDispatcher(testScheduler))
        TagRepositoryImpl(runner).suggest(TagQuery("zed"), SUGGESTION_LIMIT)
        ScanRepositoryImpl(runner).suggestTags(listOf(TagQuery("Payment · ZED", "ZED"), TagQuery("SNACKS")), null)
        assertEquals(
            listOf(SuggestSourceInput.EDITOR, SuggestSourceInput.SCAN, SuggestSourceInput.SCAN),
            store.suggestSources,
        )
    }
}
