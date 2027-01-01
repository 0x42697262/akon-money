package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.data.scan.ScanRepositoryImpl
import com.wineff.akonmoney.data.tag.TagRepositoryImpl
import com.wineff.akonmoney.domain.model.TagQuery
import com.wineff.akonmoney.domain.preferences.PayeeTagMode
import com.wineff.akonmoney.ffi.PayeeTagModeInput
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val SYNC_CONSTANTS = "../../../crates/sync/src/constants.rs"
private const val SYNC_APP_STATE = "../../../docs/sync-app-state.md"
private const val DEVICE_ONLY_LIST = "pub const DEVICE_ONLY_KEYS"
private const val LIST_END = "];"
private const val SUGGESTION_LIMIT = 3

class PayeeTagModeTest {
    @Test
    fun `the payee tag mode lives under its own synced key`() {
        assertEquals("akon-money:payee-tag-mode:v1", PreferenceKeys.PAYEE_TAG_MODE)
        val constants = File(SYNC_CONSTANTS).readText()
        val list = constants.substringAfter(DEVICE_ONLY_LIST).substringBefore(LIST_END)
        assertFalse("\"${PreferenceKeys.PAYEE_TAG_MODE}\"" in list, list)
        val row = File(SYNC_APP_STATE).readLines().single { "`${PreferenceKeys.PAYEE_TAG_MODE}`" in it }
        assertTrue(row.trimEnd().endsWith("| yes |"), row)
    }

    @Test
    fun `usual tags are the default and each mode has its own stored word`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(PayeeTagMode.UsualTags, repository.preferences().first().payeeTagMode)

        mapOf(
            PayeeTagMode.MostUsedTag to "most-used",
            PayeeTagMode.MostCommonSet to "most-common-set",
            PayeeTagMode.UsualTags to "usual",
        ).forEach { (mode, word) ->
            repository.setPayeeTagMode(mode)
            assertEquals(word, store.appState[PreferenceKeys.PAYEE_TAG_MODE])
            assertEquals(mode, repository.preferences().first().payeeTagMode)
        }
    }

    @Test
    fun `a corrupt value reads as usual tags and is reported as malformed`() {
        listOf("most used", "", "USUAL", "1", "{\"mode\":\"usual\"}").forEach { corrupt ->
            val raw = mapOf(PreferenceKeys.PAYEE_TAG_MODE to corrupt)
            assertEquals(PayeeTagMode.UsualTags, PreferenceCodec.decode(raw).payeeTagMode, corrupt)
            assertEquals(setOf(PreferenceKeys.PAYEE_TAG_MODE), PreferenceCodec.malformedKeys(raw), corrupt)
        }
        listOf("usual", "most-used", "most-common-set").forEach { saved ->
            assertEquals(emptySet(), PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.PAYEE_TAG_MODE to saved)))
        }
    }

    @Test
    fun `every suggestion asks the core with the stored mode`() = runTest {
        val store = FakeStore()
        val runner = fakeRunner(store, StandardTestDispatcher(testScheduler))
        val tags = TagRepositoryImpl(runner)
        val scans = ScanRepositoryImpl(runner)
        tags.suggest(TagQuery("Meralco"), SUGGESTION_LIMIT)
        store.appState[PreferenceKeys.PAYEE_TAG_MODE] = "most-common-set"
        scans.suggestTags(listOf(TagQuery("Transfer · Zed", "Zed")), null)
        store.appState[PreferenceKeys.PAYEE_TAG_MODE] = "most-used"
        tags.suggest(TagQuery("Meralco"), SUGGESTION_LIMIT)
        store.appState[PreferenceKeys.PAYEE_TAG_MODE] = "corrupt"
        scans.suggestTags(listOf(TagQuery("Transfer · Zed", "Zed")), null)
        assertEquals(
            listOf(
                PayeeTagModeInput.USUAL_TAGS,
                PayeeTagModeInput.MOST_COMMON_SET,
                PayeeTagModeInput.MOST_USED_TAG,
                PayeeTagModeInput.USUAL_TAGS,
            ),
            store.payeeModes,
        )
    }
}
