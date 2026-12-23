package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.MomentumSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DEFAULT_JSON = """{"threshold_minor":null,"currency":null,"excluded_tag_ids":[]}"""
private const val CUSTOM_JSON = """{"threshold_minor":250000,"currency":"PHP","excluded_tag_ids":[3,10]}"""

class MomentumSettingsCodecTest {
    private val custom =
        MomentumSettings(thresholdMinor = 250_000, thresholdCurrency = "PHP", excludedTagIds = listOf(3, 10))

    @Test
    fun `the momentum settings live in their own new key`() {
        assertEquals("akon-money:momentum:settings:v1", PreferenceKeys.MOMENTUM_SETTINGS)
    }

    @Test
    fun `the momentum settings encode to exact bytes with sorted distinct tag ids`() {
        assertEquals(DEFAULT_JSON, PreferenceCodec.encodeMomentumSettings(MomentumSettings.DEFAULT))
        assertEquals(
            CUSTOM_JSON,
            PreferenceCodec.encodeMomentumSettings(custom.copy(excludedTagIds = listOf(10, 3, 10))),
        )
    }

    @Test
    fun `the momentum settings decode what they encode and default when missing or broken`() {
        assertEquals(custom, PreferenceCodec.decode(mapOf(PreferenceKeys.MOMENTUM_SETTINGS to CUSTOM_JSON)).momentum)
        assertEquals(MomentumSettings.DEFAULT, PreferenceCodec.decode(emptyMap()).momentum)
        listOf("{", "[]", """{"threshold_minor":"250000"}""", """{"threshold_minor":0}""").forEach { broken ->
            assertEquals(
                MomentumSettings.DEFAULT.thresholdMinor,
                PreferenceCodec.decode(mapOf(PreferenceKeys.MOMENTUM_SETTINGS to broken)).momentum.thresholdMinor,
                broken,
            )
        }
        val partial = """{"excluded_tag_ids":[7,"x",7]}"""
        assertEquals(
            MomentumSettings(excludedTagIds = listOf(7)),
            PreferenceCodec.decode(mapOf(PreferenceKeys.MOMENTUM_SETTINGS to partial)).momentum,
        )
    }

    @Test
    fun `only broken momentum settings are malformed`() {
        val good = mapOf(PreferenceKeys.MOMENTUM_SETTINGS to CUSTOM_JSON)
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(good))
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.MOMENTUM_SETTINGS to DEFAULT_JSON)))
        listOf("{", "[]", """{"threshold_minor":-5}""", """{"excluded_tag_ids":["3"]}""", """{"currency":1}""")
            .forEach { broken ->
                assertEquals(
                    setOf(PreferenceKeys.MOMENTUM_SETTINGS),
                    PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.MOMENTUM_SETTINGS to broken)),
                    broken,
                )
            }
    }

    @Test
    fun `saving momentum settings writes the exact JSON and reads it back`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setMomentumSettings(custom)
        assertEquals(CUSTOM_JSON, store.appState[PreferenceKeys.MOMENTUM_SETTINGS])
        assertEquals(custom, repository.preferences().first().momentum)
        repository.setMomentumSettings(MomentumSettings.DEFAULT)
        assertEquals(DEFAULT_JSON, store.appState[PreferenceKeys.MOMENTUM_SETTINGS])
        assertEquals(listOf(PreferenceKeys.MOMENTUM_SETTINGS), store.appState.keys.toList())
    }
}
