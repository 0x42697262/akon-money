package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.ffi.KeystoreFailure
import java.security.GeneralSecurityException
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

private class ReversingSealer : SecretSealer {
    var fail = false

    override fun seal(plaintext: ByteArray): ByteArray {
        if (fail) throw GeneralSecurityException("key invalidated")
        return plaintext.reversedArray()
    }

    override fun unseal(sealed: ByteArray): ByteArray {
        if (fail) throw GeneralSecurityException("key invalidated")
        return sealed.reversedArray()
    }
}

class KeystoreBridgeTest {
    @Test
    fun `sealing round-trips and the plaintext copy handed over is wiped`() {
        val bridge = KeystoreBridge(ReversingSealer())
        val plaintext = byteArrayOf(1, 2, 3)
        val sealed = bridge.seal(plaintext)
        assertTrue(plaintext.all { it == 0.toByte() })
        assertContentEquals(byteArrayOf(1, 2, 3), bridge.unseal(sealed))
    }

    @Test
    fun `a keystore error is a refusal that carries nothing`() {
        val sealer = ReversingSealer().apply { fail = true }
        val bridge = KeystoreBridge(sealer)
        val plaintext = byteArrayOf(9, 9)
        assertFailsWith<KeystoreFailure.Refused> { bridge.seal(plaintext) }
        assertTrue(plaintext.all { it == 0.toByte() })
        assertFailsWith<KeystoreFailure.Refused> { bridge.unseal(byteArrayOf(1)) }
    }
}
