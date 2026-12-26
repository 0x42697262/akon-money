package com.wineff.akonmoney.data.sync

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val KEY_LITERAL = Regex("\"(akon-money[.:][^\"$]*)\"")
private const val MAIN_SOURCES = "src/main/kotlin"
private const val SETTING_SCREENS_FILE = "SettingScreens.kt"
private const val DATABASE_SUFFIX = ".db"

class SettingScreensTest {
    private fun keysTheAppUses(): Set<String> = File(MAIN_SOURCES).walkTopDown()
        .filter { it.isFile && it.extension == "kt" && it.name != SETTING_SCREENS_FILE }
        .flatMap { file -> KEY_LITERAL.findAll(file.readText()).map { it.groupValues[1] } }
        .filterNot { it.endsWith(DATABASE_SUFFIX) }
        .toSet()

    @Test
    fun `every app_state key the app uses names the screen that holds it`() {
        val keys = keysTheAppUses()
        assertTrue(keys.isNotEmpty())
        assertEquals(emptyList(), keys.filter { SettingScreens.of(it) == null }.sorted())
    }
}
