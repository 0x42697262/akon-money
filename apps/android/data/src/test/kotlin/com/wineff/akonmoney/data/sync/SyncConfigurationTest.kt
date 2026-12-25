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

class SyncConfigurationKnownAnswerTest {
    @Test
    fun `the pinned key property is exactly 64 hex digits, read as these 32 bytes`() {
        val hex = "8f3a1c0e5b7d924660aa13fe2c4b9d0157e8a6c3b2f1d0e9c8b7a69584736251"
        val expected = byteArrayOf(
            0x8f.toByte(), 0x3a, 0x1c, 0x0e, 0x5b, 0x7d, 0x92.toByte(), 0x46, 0x60, 0xaa.toByte(), 0x13, 0xfe.toByte(),
            0x2c, 0x4b, 0x9d.toByte(), 0x01, 0x57, 0xe8.toByte(), 0xa6.toByte(), 0xc3.toByte(), 0xb2.toByte(),
            0xf1.toByte(), 0xd0.toByte(), 0xe9.toByte(), 0xc8.toByte(), 0xb7.toByte(), 0xa6.toByte(), 0x95.toByte(),
            0x84.toByte(), 0x73, 0x62, 0x51,
        )
        assertContentEquals(expected, SyncConfiguration.of("https://sync.example.org", hex)?.serverKey())
        val signed = "+" + hex.drop(1)
        assertNull(SyncConfiguration.of("https://sync.example.org", signed))
        assertNull(SyncConfiguration.of("https://sync.example.org", "0x" + hex.drop(2)))
        assertNull(SyncConfiguration.of("https://sync.example.org", hex.take(31) + " " + hex.drop(32)))
    }
}
