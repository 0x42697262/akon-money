package com.wineff.akonmoney.data.scan

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wineff.akonmoney.domain.scan.ScanReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.test.assertTrue

@RunWith(AndroidJUnit4::class)
class ScanReaderDeviceTest {
    private val images =
        AndroidScanImages(
            InstrumentationRegistry.getInstrumentation().targetContext,
            Dispatchers.IO,
            System::currentTimeMillis,
        )

    private suspend fun read(reader: ScanReader): String =
        images.readSample(reader) {}.lines.joinToString("\n") { it.text }

    @Test
    fun theBundledModelsReadTheSyntheticSampleOnTheDevice() = runTest {
        for (reader in listOf(ScanReader.Small, ScanReader.Tiny)) {
            val text = read(reader)
            assertTrue("TOTAL" in text && "1,234.00" in text && "390.00" in text, "$reader read:\n$text")
        }
    }

    @Test
    fun theModelNoticesAreBundled() {
        assertTrue(images.notices().all { it.text.isNotBlank() })
    }
}
