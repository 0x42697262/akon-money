package com.wineff.akonmoney.data.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.wineff.akonmoney.ffi.KeystoreFailure
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import java.security.GeneralSecurityException
import java.security.KeyStore
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

private const val ALIAS = "akon-money-sync-test"
private const val OTHER_ALIAS = "akon-money-sync-test-other"

@RunWith(AndroidJUnit4::class)
class AndroidKeyStoreSealerTest {
    @After
    fun removeKeys() {
        val store = KeyStore.getInstance(SyncConstants.ANDROID_KEY_STORE).apply { load(null) }
        listOf(ALIAS, OTHER_ALIAS).forEach { alias -> if (store.containsAlias(alias)) store.deleteEntry(alias) }
    }

    @Test
    fun sealedBytesRoundTripAndDoNotContainThePlaintext() {
        val sealer = AndroidKeyStoreSealer(ALIAS)
        val plaintext = ByteArray(PLAINTEXT_BYTES) { index -> index.toByte() }
        val sealed = sealer.seal(plaintext)
        assertFalse(sealed.toList().windowed(plaintext.size).any { it == plaintext.toList() })
        assertContentEquals(plaintext, sealer.unseal(sealed))
    }

    @Test
    fun anAlteredBlobOrAnotherKeyNeverUnseals() {
        val sealed = AndroidKeyStoreSealer(ALIAS).seal(byteArrayOf(1, 2, 3))
        val altered = sealed.copyOf().also { it[it.size - 1] = (it[it.size - 1] + 1).toByte() }
        assertFailsWith<GeneralSecurityException> { AndroidKeyStoreSealer(ALIAS).unseal(altered) }
        AndroidKeyStoreSealer(OTHER_ALIAS).seal(byteArrayOf(0))
        assertFailsWith<GeneralSecurityException> { AndroidKeyStoreSealer(OTHER_ALIAS).unseal(sealed) }
    }

    @Test
    fun aLostKeyIsARefusalAndNeverADeletion() {
        val sealed = AndroidKeyStoreSealer(ALIAS).seal(byteArrayOf(4, 5, 6))
        removeKeys()
        assertFailsWith<KeystoreFailure.Refused> { KeystoreBridge(AndroidKeyStoreSealer(ALIAS)).unseal(sealed) }
    }

    private companion object {
        const val PLAINTEXT_BYTES = 102
    }
}
