package com.wineff.akonmoney.ui.core.format

import kotlin.test.Test
import kotlin.test.assertEquals

class ByteFormatTest {
    @Test
    fun `bytes use binary steps with one decimal above a kilobyte`() {
        assertEquals("0 B", formatBytes(0))
        assertEquals("900 B", formatBytes(900))
        assertEquals("1 KB", formatBytes(1_024))
        assertEquals("182.5 KB", formatBytes(186_880))
        assertEquals("1.2 MB", formatBytes(1_258_291))
        assertEquals("1 MB", formatBytes(1_048_576))
        assertEquals("2.5 GB", formatBytes(2_684_354_560))
    }
}
