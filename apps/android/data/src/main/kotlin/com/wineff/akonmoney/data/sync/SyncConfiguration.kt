package com.wineff.akonmoney.data.sync

import java.net.URI

class SyncConfiguration private constructor(val serverUrl: String, private val key: ByteArray) {
    fun serverKey(): ByteArray = key.copyOf()

    companion object {
        fun of(serverUrl: String, serverKeyHex: String): SyncConfiguration? {
            val url = serverUrl.trim().trimEnd('/')
            val key = keyOf(serverKeyHex.trim())
            return if (key != null && isHttpsServer(url)) SyncConfiguration(url, key) else null
        }

        private fun isHttpsServer(url: String): Boolean {
            val uri = runCatching { URI(url) }.getOrNull()
            return uri != null && uri.scheme == SyncConstants.HTTPS_SCHEME && !uri.host.isNullOrEmpty()
        }

        private fun keyOf(hex: String): ByteArray? {
            val digits = hex.chunked(SyncConstants.HEX_DIGITS_PER_BYTE).map { it.toIntOrNull(SyncConstants.HEX_RADIX) }
            val wellFormed = hex.length == SyncConstants.SERVER_KEY_BYTES * SyncConstants.HEX_DIGITS_PER_BYTE &&
                digits.all { it != null }
            return if (wellFormed) digits.map { checkNotNull(it).toByte() }.toByteArray() else null
        }
    }
}
