package com.wineff.akonmoney.data.scan

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.preferences.PreferenceCodec
import com.wineff.akonmoney.data.preferences.PreferenceKeys
import com.wineff.akonmoney.domain.scan.ScanDetail
import com.wineff.akonmoney.domain.scan.ScanReviewLayout
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SYNC_CONSTANTS = "../../../crates/sync/src/constants.rs"
private const val DEVICE_ONLY_LIST = "pub const DEVICE_ONLY_KEYS"
private const val LIST_END = "];"

class ScanDisplaySettingsTest {
    @Test
    fun `the progress detail and the review layout live under their own device-only keys`() {
        assertEquals("akon-money:scan-progress-detail:v1", PreferenceKeys.SCAN_PROGRESS_DETAIL)
        assertEquals("akon-money:scan-review-layout:v1", PreferenceKeys.SCAN_REVIEW_LAYOUT)
        val list = File(SYNC_CONSTANTS).readText().substringAfter(DEVICE_ONLY_LIST).substringBefore(LIST_END)
        assertTrue("\"${PreferenceKeys.SCAN_PROGRESS_DETAIL}\"" in list, list)
        assertTrue("\"${PreferenceKeys.SCAN_REVIEW_LAYOUT}\"" in list, list)
    }

    @Test
    fun `detailed and sections are the defaults and each choice has its own stored word`() = runTest {
        val store = FakeStore()
        val repository = ScanSettingsRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler))) { "{}" }
        val defaults = repository.settings().first()
        assertEquals(ScanDetail.Detailed, defaults.detail)
        assertEquals(ScanReviewLayout.Sections, defaults.layout)

        val words =
            mapOf(
                ScanDetail.Minimal to "minimal",
                ScanDetail.Standard to "standard",
                ScanDetail.Detailed to "detailed",
                ScanDetail.Technical to "technical",
            )
        words.forEach { (detail, word) ->
            repository.setDetail(detail)
            assertEquals(word, store.appState[PreferenceKeys.SCAN_PROGRESS_DETAIL])
            assertEquals(detail, repository.settings().first().detail)
        }
        repository.setLayout(ScanReviewLayout.Tabs)
        assertEquals("tabs", store.appState[PreferenceKeys.SCAN_REVIEW_LAYOUT])
        assertEquals(ScanReviewLayout.Tabs, repository.settings().first().layout)
        repository.setLayout(ScanReviewLayout.Sections)
        assertEquals("sections", store.appState[PreferenceKeys.SCAN_REVIEW_LAYOUT])
    }

    @Test
    fun `a corrupt value reads as the default and is reported as malformed`() {
        listOf("verbose", "", "DETAILED", "{\"level\":\"minimal\"}").forEach { corrupt ->
            val raw =
                mapOf(PreferenceKeys.SCAN_PROGRESS_DETAIL to corrupt, PreferenceKeys.SCAN_REVIEW_LAYOUT to corrupt)
            val decoded = ScanSettingsCodec.decode(raw)
            assertEquals(ScanDetail.Detailed, decoded.detail, corrupt)
            assertEquals(ScanReviewLayout.Sections, decoded.layout, corrupt)
            assertEquals(
                setOf(PreferenceKeys.SCAN_PROGRESS_DETAIL, PreferenceKeys.SCAN_REVIEW_LAYOUT),
                PreferenceCodec.malformedKeys(raw),
                corrupt,
            )
        }
        val saved = mapOf(
            PreferenceKeys.SCAN_PROGRESS_DETAIL to "technical",
            PreferenceKeys.SCAN_REVIEW_LAYOUT to "tabs",
        )
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(saved))
    }
}
