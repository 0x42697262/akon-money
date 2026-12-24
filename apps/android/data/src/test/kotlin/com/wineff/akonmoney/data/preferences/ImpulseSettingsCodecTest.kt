package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.ImpulseSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DEFAULT_JSON = """{"threshold_minor":null,"currency":null,"tag_ids":null}"""
private const val CUSTOM_JSON = """{"threshold_minor":20000,"currency":"PHP","tag_ids":[3,10]}"""

class ImpulseSettingsCodecTest {
    private val custom = ImpulseSettings(thresholdMinor = 20_000, thresholdCurrency = "PHP", tagIds = listOf(3, 10))

    @Test
    fun `the impulse settings live in their own new key`() {
        assertEquals("akon-money:impulse:settings:v1", PreferenceKeys.IMPULSE_SETTINGS)
    }

    @Test
    fun `the impulse settings encode to exact bytes with sorted distinct tag ids and null for the default names`() {
        assertEquals(DEFAULT_JSON, PreferenceCodec.encodeImpulseSettings(ImpulseSettings.DEFAULT))
        assertEquals(CUSTOM_JSON, PreferenceCodec.encodeImpulseSettings(custom.copy(tagIds = listOf(10, 3, 10))))
        assertEquals(DEFAULT_JSON, PreferenceCodec.encodeImpulseSettings(ImpulseSettings(tagIds = emptyList())))
    }

    @Test
    fun `the impulse settings decode what they encode and default when missing or broken`() {
        assertEquals(custom, PreferenceCodec.decode(mapOf(PreferenceKeys.IMPULSE_SETTINGS to CUSTOM_JSON)).impulse)
        assertEquals(ImpulseSettings.DEFAULT, PreferenceCodec.decode(emptyMap()).impulse)
        assertEquals(
            ImpulseSettings.DEFAULT,
            PreferenceCodec.decode(mapOf(PreferenceKeys.IMPULSE_SETTINGS to DEFAULT_JSON)).impulse,
        )
        listOf("{", "[]", """{"threshold_minor":"20000"}""", """{"threshold_minor":0}""", """{"tag_ids":[]}""")
            .forEach { broken ->
                assertEquals(
                    ImpulseSettings.DEFAULT,
                    PreferenceCodec.decode(mapOf(PreferenceKeys.IMPULSE_SETTINGS to broken)).impulse,
                    broken,
                )
            }
        val partial = """{"tag_ids":[7,"x",7,2]}"""
        assertEquals(
            ImpulseSettings(tagIds = listOf(2, 7)),
            PreferenceCodec.decode(mapOf(PreferenceKeys.IMPULSE_SETTINGS to partial)).impulse,
        )
        val orphan = """{"threshold_minor":null,"currency":"PHP","tag_ids":null}"""
        assertEquals(
            ImpulseSettings.DEFAULT,
            PreferenceCodec.decode(mapOf(PreferenceKeys.IMPULSE_SETTINGS to orphan)).impulse,
        )
    }

    @Test
    fun `only broken impulse settings are malformed`() {
        listOf(CUSTOM_JSON, DEFAULT_JSON, """{"tag_ids":[]}""", "{}").forEach { good ->
            assertEquals(
                emptySet(),
                PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.IMPULSE_SETTINGS to good)),
                good,
            )
        }
        listOf(
            "{",
            "[]",
            """{"threshold_minor":-5}""",
            """{"tag_ids":["3"]}""",
            """{"tag_ids":3}""",
            """{"currency":1}""",
        )
            .forEach { broken ->
                assertEquals(
                    setOf(PreferenceKeys.IMPULSE_SETTINGS),
                    PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.IMPULSE_SETTINGS to broken)),
                    broken,
                )
            }
    }

    @Test
    fun `saving impulse settings writes the exact JSON to its key only and reads it back`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setImpulseSettings(custom)
        assertEquals(CUSTOM_JSON, store.appState[PreferenceKeys.IMPULSE_SETTINGS])
        assertEquals(custom, repository.preferences().first().impulse)
        repository.setImpulseSettings(ImpulseSettings.DEFAULT)
        assertEquals(DEFAULT_JSON, store.appState[PreferenceKeys.IMPULSE_SETTINGS])
        assertEquals(listOf(PreferenceKeys.IMPULSE_SETTINGS), store.appState.keys.toList())
    }
}
