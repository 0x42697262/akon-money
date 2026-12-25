package com.wineff.akonmoney.data.sync

import com.wineff.akonmoney.data.BuildConfig
import java.net.URI

class SyncConfiguration private constructor(val serverUrl: String, private val key: ByteArray) {
    fun serverKey(): ByteArray = key.copyOf()

    companion object {
        private const val KEY_HEX_DIGITS = SyncConstants.SERVER_KEY_BYTES * SyncConstants.HEX_DIGITS_PER_BYTE
        private val KEY_FORMAT = Regex("[0-9a-fA-F]{$KEY_HEX_DIGITS}")

        fun fromBuild(): SyncConfiguration? = of(BuildConfig.SYNC_SERVER_URL, BuildConfig.SYNC_SERVER_KEY)

        fun of(serverUrl: String, serverKeyHex: String): SyncConfiguration? {
            val url = serverUrl.trim().trimEnd('/')
            val key = keyOf(serverKeyHex.trim())
            return if (key != null && isHttpsServer(url)) SyncConfiguration(url, key) else null
        }

        private fun isHttpsServer(url: String): Boolean {
            val uri = runCatching { URI(url) }.getOrNull()
            return uri != null && uri.scheme == SyncConstants.HTTPS_SCHEME && !uri.host.isNullOrEmpty()
        }

        private fun keyOf(hex: String): ByteArray? = if (KEY_FORMAT.matches(hex)) {
            hex.chunked(SyncConstants.HEX_DIGITS_PER_BYTE)
                .map { it.toInt(SyncConstants.HEX_RADIX).toByte() }
                .toByteArray()
        } else {
            null
        }
    }
}
