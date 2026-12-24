package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.ScenariosSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val DEFAULT_JSON =
    """{"growth_basis_points":null,"chart_years":null,"goal_minor":null,"set_aside_minor":null,"currency":null}"""
private const val CUSTOM_JSON =
    """{"growth_basis_points":650,"chart_years":20,"goal_minor":20000000,"set_aside_minor":500000,"currency":"PHP"}"""

class ScenariosSettingsCodecTest {
    private val custom =
        ScenariosSettings(
            growthBasisPoints = 650,
            chartYears = 20,
            goalMinor = 20_000_000,
            setAsideMinor = 500_000,
            currency = "PHP",
        )

    @Test
    fun `the scenarios settings live in their own new key`() {
        assertEquals("akon-money:scenarios:settings:v1", PreferenceKeys.SCENARIOS_SETTINGS)
    }

    @Test
    fun `the scenarios settings encode to exact bytes in a fixed field order with null for unset`() {
        assertEquals(DEFAULT_JSON, PreferenceCodec.encodeScenariosSettings(ScenariosSettings.DEFAULT))
        assertEquals(CUSTOM_JSON, PreferenceCodec.encodeScenariosSettings(custom))
        val zeroRate =
            """{"growth_basis_points":0,"chart_years":5,"goal_minor":null,"set_aside_minor":null,"currency":null}"""
        assertEquals(zeroRate, PreferenceCodec.encodeScenariosSettings(ScenariosSettings(0, 5)))
    }

    @Test
    fun `the scenarios settings decode what they encode and keep the valid parts of a broken value`() {
        assertEquals(custom, PreferenceCodec.decode(mapOf(PreferenceKeys.SCENARIOS_SETTINGS to CUSTOM_JSON)).scenarios)
        assertEquals(ScenariosSettings.DEFAULT, PreferenceCodec.decode(emptyMap()).scenarios)
        listOf("{", "[]", """{"goal_minor":"5"}""", """{"goal_minor":0,"currency":"PHP"}""", """{"chart_years":0}""")
            .forEach { broken ->
                assertEquals(
                    ScenariosSettings.DEFAULT,
                    PreferenceCodec.decode(mapOf(PreferenceKeys.SCENARIOS_SETTINGS to broken)).scenarios,
                    broken,
                )
            }
        val partial = """{"growth_basis_points":"6","chart_years":10,"set_aside_minor":100,"currency":"USD"}"""
        assertEquals(
            ScenariosSettings(chartYears = 10, setAsideMinor = 100, currency = "USD"),
            PreferenceCodec.decode(mapOf(PreferenceKeys.SCENARIOS_SETTINGS to partial)).scenarios,
        )
    }

    @Test
    fun `only broken scenarios settings are malformed`() {
        listOf(CUSTOM_JSON, DEFAULT_JSON, "{}").forEach { good ->
            assertEquals(
                emptySet(),
                PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.SCENARIOS_SETTINGS to good)),
                good,
            )
        }
        listOf("{", "[]", """{"goal_minor":-5}""", """{"chart_years":"10"}""", """{"currency":1}""").forEach { broken ->
            assertEquals(
                setOf(PreferenceKeys.SCENARIOS_SETTINGS),
                PreferenceCodec.malformedKeys(mapOf(PreferenceKeys.SCENARIOS_SETTINGS to broken)),
                broken,
            )
        }
    }

    @Test
    fun `saving scenarios settings writes the exact JSON to its key only and reads it back`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        repository.setScenariosSettings(custom)
        assertEquals(CUSTOM_JSON, store.appState[PreferenceKeys.SCENARIOS_SETTINGS])
        assertEquals(custom, repository.preferences().first().scenarios)
        assertEquals(listOf(PreferenceKeys.SCENARIOS_SETTINGS), store.appState.keys.toList())
    }
}
