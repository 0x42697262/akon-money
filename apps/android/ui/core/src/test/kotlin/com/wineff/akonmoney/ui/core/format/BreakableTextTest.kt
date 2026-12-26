package com.wineff.akonmoney.ui.core.format

import kotlin.test.Test
import kotlin.test.assertEquals

private const val ZERO_WIDTH_SPACE = '\u200B'

class BreakableTextTest {
    @Test
    fun `a file name may break after each hyphen and dot and reads the same`() {
        val name = "akon-money-before-sign-in-2026-11-15.db"
        val shown = breakableFileName(name)
        assertEquals(name, shown.filterNot { it == ZERO_WIDTH_SPACE })
        assertEquals(
            listOf("akon-", "money-", "before-", "sign-", "in-", "2026-", "11-", "15.", "db"),
            shown.split(ZERO_WIDTH_SPACE),
        )
    }

    @Test
    fun `a name with nothing to break at is left as it is`() {
        assertEquals("backup", breakableFileName("backup"))
    }
}
