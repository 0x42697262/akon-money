package com.wineff.akonmoney.data.sync

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val KEY_HEX = "00112233445566778899aabbccddeeff00112233445566778899aabbccddeeff"
private const val SERVER = "https://sync.example.org"

class SyncConfigurationTest {
    @Test
    fun `a build without the server url or key has sync not configured`() {
        assertNull(SyncConfiguration.of("", KEY_HEX))
        assertNull(SyncConfiguration.of(SERVER, ""))
        assertNull(SyncConfiguration.of("  ", "  "))
    }

    @Test
    fun `only an https server and a 32 byte hex key make a configuration`() {
        assertNull(SyncConfiguration.of("http://sync.example.org", KEY_HEX))
        assertNull(SyncConfiguration.of("ftp://sync.example.org", KEY_HEX))
        assertNull(SyncConfiguration.of(SERVER, KEY_HEX.dropLast(2)))
        assertNull(SyncConfiguration.of(SERVER, KEY_HEX.replaceFirst('0', 'g')))
        val configured = SyncConfiguration.of("$SERVER/", KEY_HEX.uppercase())
        assertEquals(SERVER, configured?.serverUrl)
        assertContentEquals(
            ByteArray(KEY_BYTES) { index ->
                (index % HALF * PAIR_STEP).toByte()
            },
            configured?.serverKey(),
        )
    }

    private companion object {
        const val KEY_BYTES = 32
        const val HALF = 16
        const val PAIR_STEP = 0x11
    }
}
