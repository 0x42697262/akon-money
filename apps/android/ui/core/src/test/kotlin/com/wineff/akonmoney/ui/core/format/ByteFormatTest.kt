package com.wineff.akonmoney.ui.core.format

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ByteFormatTest {
    private val resources = ApplicationProvider.getApplicationContext<Context>().resources

    @Test
    fun `bytes use binary steps with one decimal above a kilobyte`() {
        assertEquals("0 B", formatBytes(0, resources))
        assertEquals("900 B", formatBytes(900, resources))
        assertEquals("1 KB", formatBytes(1_024, resources))
        assertEquals("182.5 KB", formatBytes(186_880, resources))
        assertEquals("1.2 MB", formatBytes(1_258_291, resources))
        assertEquals("1 MB", formatBytes(1_048_576, resources))
        assertEquals("2.5 GB", formatBytes(2_684_354_560, resources))
    }

    @Test
    fun `byteSize splits the amount from its unit`() {
        assertEquals(ByteSize("182.5", ByteUnit.Kilobytes), byteSize(186_880))
    }
}
