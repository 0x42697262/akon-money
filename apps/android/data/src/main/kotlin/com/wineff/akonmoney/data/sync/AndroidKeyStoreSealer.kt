package com.wineff.akonmoney.data.sync

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class AndroidKeyStoreSealer(private val alias: String = SyncConstants.KEY_ALIAS) : SecretSealer {
    override fun seal(plaintext: ByteArray): ByteArray {
        val cipher = Cipher.getInstance(SyncConstants.CIPHER)
        cipher.init(Cipher.ENCRYPT_MODE, key(create = true))
        val iv = cipher.iv
        if (iv.size != SyncConstants.GCM_IV_BYTES) throw GeneralSecurityException()
        val sealed = cipher.doFinal(plaintext)
        return byteArrayOf(SyncConstants.SEAL_FORMAT) + iv + sealed
    }

    override fun unseal(sealed: ByteArray): ByteArray {
        val header = 1 + SyncConstants.GCM_IV_BYTES
        if (sealed.size <= header || sealed[0] != SyncConstants.SEAL_FORMAT) throw GeneralSecurityException()
        val cipher = Cipher.getInstance(SyncConstants.CIPHER)
        val iv = sealed.copyOfRange(1, header)
        cipher.init(Cipher.DECRYPT_MODE, key(create = false), GCMParameterSpec(SyncConstants.GCM_TAG_BITS, iv))
        return cipher.doFinal(sealed, header, sealed.size - header)
    }

    private fun key(create: Boolean): SecretKey {
        val store = KeyStore.getInstance(SyncConstants.ANDROID_KEY_STORE).apply { load(null) }
        val existing = store.getKey(alias, null) as? SecretKey
        if (existing != null) return existing
        if (!create) throw GeneralSecurityException()
        return generate(strongBox = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P)
    }

    private fun generate(strongBox: Boolean): SecretKey {
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, SyncConstants.ANDROID_KEY_STORE)
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(SyncConstants.KEY_BITS)
            .setRandomizedEncryptionRequired(true)
            .setUserAuthenticationRequired(false)
        if (strongBox && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) spec.setIsStrongBoxBacked(true)
        return try {
            generator.init(spec.build())
            generator.generateKey()
        } catch (unavailable: ProviderException) {
            if (!strongBox) throw unavailable
            generate(strongBox = false)
        }
    }
}
