package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.ffi.KeystoreFailure
import com.wineff.akonmoney.ffi.KeystoreSealer
import java.io.IOException
import java.security.GeneralSecurityException

interface SecretSealer {
    fun seal(plaintext: ByteArray): ByteArray

    fun unseal(sealed: ByteArray): ByteArray
}

class KeystoreBridge(private val sealer: SecretSealer) : KeystoreSealer {
    override fun seal(plaintext: ByteArray): ByteArray = try {
        refusing { sealer.seal(plaintext) }
    } finally {
        plaintext.fill(0)
    }

    override fun unseal(sealed: ByteArray): ByteArray = refusing { sealer.unseal(sealed) }

    private inline fun <T> refusing(block: () -> T): T = try {
        block()
    } catch (failure: GeneralSecurityException) {
        throw KeystoreFailure.Refused().apply { initCause(failure) }
    } catch (failure: IOException) {
        throw KeystoreFailure.Refused().apply { initCause(failure) }
    } catch (failure: IllegalStateException) {
        throw KeystoreFailure.Refused().apply { initCause(failure) }
    }
}
