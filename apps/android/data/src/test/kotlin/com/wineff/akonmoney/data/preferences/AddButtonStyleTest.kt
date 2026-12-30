package com.wineff.akonmoney.data.preferences

import com.wineff.akonmoney.data.FakeStore
import com.wineff.akonmoney.data.fakeRunner
import com.wineff.akonmoney.domain.preferences.AddButtonStyle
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

class AddButtonStyleTest {
    @Test
    fun `the add button style lives under its own device-only key`() {
        assertEquals("akon-money:add-button-style:v1", PreferenceKeys.ADD_BUTTON_STYLE)
        val constants = File(SYNC_CONSTANTS).readText()
        val list = constants.substringAfter(DEVICE_ONLY_LIST).substringBefore(LIST_END)
        assertTrue("\"${PreferenceKeys.ADD_BUTTON_STYLE}\"" in list, list)
    }

    @Test
    fun `the bottom sheet is the default and each style has its own stored word`() = runTest {
        val store = FakeStore()
        val repository = PreferencesRepositoryImpl(fakeRunner(store, StandardTestDispatcher(testScheduler)))
        assertEquals(AddButtonStyle.Sheet, repository.preferences().first().addButtonStyle)

        repository.setAddButtonStyle(AddButtonStyle.SpeedDial)
        assertEquals("speed-dial", store.appState[PreferenceKeys.ADD_BUTTON_STYLE])
        assertEquals(AddButtonStyle.SpeedDial, repository.preferences().first().addButtonStyle)

        repository.setAddButtonStyle(AddButtonStyle.Sheet)
        assertEquals("sheet", store.appState[PreferenceKeys.ADD_BUTTON_STYLE])
        assertEquals(AddButtonStyle.Sheet, repository.preferences().first().addButtonStyle)
    }

    @Test
    fun `a corrupt value reads as the bottom sheet and is reported as malformed`() {
        listOf("dial", "", "SPEED-DIAL", "{\"style\":\"sheet\"}").forEach { corrupt ->
            val raw = mapOf(PreferenceKeys.ADD_BUTTON_STYLE to corrupt)
            assertEquals(AddButtonStyle.Sheet, PreferenceCodec.decode(raw).addButtonStyle, corrupt)
            assertEquals(setOf(PreferenceKeys.ADD_BUTTON_STYLE), PreferenceCodec.malformedKeys(raw), corrupt)
        }
        val saved = mapOf(PreferenceKeys.ADD_BUTTON_STYLE to "speed-dial")
        assertEquals(emptySet(), PreferenceCodec.malformedKeys(saved))
    }
}
